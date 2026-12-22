/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.search;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import de.jare.rewisp.model.ErrorType;
import de.jare.rewisp.api.RewispException;

/**
 * Search sessions for paginated search results (concept
 * {@code docs/KONZEPT-search-pagination.md}): a session stores only the normalized search
 * parameters plus the snapshot key at creation time — results are recomputed deterministically
 * on {@code search_next} (stateless replay), so a session is stale as soon as the project's
 * effective snapshot changes (edit, reload, external change).
 *
 * @author Janusch Rentenatus
 */
public final class SearchSessions {

    /** Default page size when the caller passes no limit. */
    public static final int DEFAULT_LIMIT = 100;
    /** Hard upper bound for one page. */
    public static final int MAX_LIMIT = 1000;
    /** Default time-to-live of a session. */
    public static final long DEFAULT_TTL_MILLIS = 10 * 60 * 1000L;

    /** Kind of a paginated search. */
    public enum Kind { SEARCH_SOURCE, FIND_REFERENCES, LIST_CLASSES }

    /** One search session: normalized parameters + progress, never the (large) result list. */
    public record Session(String id, String project, Kind kind, Map<String, Object> params,
            String snapshotKey, int nextOffset, int limit, long createdAtMillis, long ttlMillis) {
    }

    /**
     * Uniform paged result envelope: metadata plus the slice of items, a ready-to-use
     * {@code next} hint for the agent (null when there are no more results) and optional
     * kind-specific counters in {@code stats} (e.g. occurrences/files for search_source).
     */
    public record Page<T>(String searchId, Kind kind, String project, int offset, int limit,
            int total, boolean hasMore, String next, List<T> items, Map<String, Object> stats) {
        public Page(String searchId, Kind kind, String project, int offset, int limit,
                int total, boolean hasMore, String next, List<T> items) {
            this(searchId, kind, project, offset, limit, total, hasMore, next, items, Map.of());
        }
    }

    /** Public view of a session for {@code search_list}. */
    public record SessionInfo(String id, Kind kind, String project, String paramsSummary,
            int offset, int total, int limit, boolean stale, String createdAt) {
    }

    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();
    private final long ttlMillis;

    public SearchSessions() {
        this(DEFAULT_TTL_MILLIS);
    }

    public SearchSessions(long ttlMillis) {
        this.ttlMillis = ttlMillis;
    }

    /** Normalizes and bounds the requested page size. */
    public static int normalizeLimit(Integer limit) {
        if (limit == null || limit <= 0) return DEFAULT_LIMIT;
        if (limit > MAX_LIMIT) {
            throw new RewispException(ErrorType.SEARCH_LIMIT_EXCEEDED,
                    "limit must be <= " + MAX_LIMIT + " (got " + limit + ")",
                    Map.of("limit", limit, "maxLimit", MAX_LIMIT));
        }
        return limit;
    }

    /** Creates a session (only when paging is actually needed, i.e. total > limit). */
    public Session create(String project, Kind kind, Map<String, Object> params, String snapshotKey, int limit) {
        sweep();
        Session s = new Session(UUID.randomUUID().toString(), project, kind,
                Map.copyOf(params), snapshotKey, 0, limit, System.currentTimeMillis(), ttlMillis);
        sessions.put(s.id(), s);
        return s;
    }

    /** Raw lookup without staleness check (used by search_next to find the owning project). */
    public Session findRaw(String id) {
        sweep();
        return sessions.get(id);
    }

    /** Looks up a session; throws NOT_FOUND (unknown/expired/other project) or STALE (snapshot changed). */
    public Session require(String id, String currentSnapshotKey) {
        sweep();
        Session s = sessions.get(id);
        if (s == null) {
            throw new RewispException(ErrorType.SEARCH_SESSION_NOT_FOUND,
                    "Unknown or expired search session '" + id + "'. Re-run the original search.",
                    Map.of("searchId", id));
        }
        if (!s.snapshotKey().equals(currentSnapshotKey)) {
            throw new RewispException(ErrorType.SEARCH_SESSION_STALE,
                    "Search session '" + id + "' is stale: the project changed since the search was created "
                            + "(snapshot " + s.snapshotKey() + " -> " + currentSnapshotKey + "). "
                            + "Re-run the original search_source/find_references/list_classes call.",
                    Map.of("searchId", id));
        }
        return s;
    }

    /** Advances the session offset by the number of items actually returned. */
    public void advance(String id, int consumed) {
        Session s = sessions.get(id);
        if (s != null) {
            sessions.put(id, new Session(s.id(), s.project(), s.kind(), s.params(), s.snapshotKey(),
                    s.nextOffset() + consumed, s.limit(), s.createdAtMillis(), s.ttlMillis()));
        }
    }

    public boolean close(String id) {
        return sessions.remove(id) != null;
    }

    /** All live sessions across all projects (for the {@code status} tool, N129). */
    public List<SessionInfo> listAll() {
        sweep();
        List<SessionInfo> out = new ArrayList<>();
        sessions.values().stream()
                .sorted(Comparator.comparing(Session::createdAtMillis))
                .forEach(s -> out.add(new SessionInfo(s.id(), s.kind(), s.project(),
                        String.valueOf(s.params()), s.nextOffset(), -1, s.limit(),
                        false, Instant.ofEpochMilli(s.createdAtMillis()).toString())));
        return out;
    }

    /** All live sessions of a project, with a staleness flag against the current snapshot key. */
    public List<SessionInfo> list(String project, String currentSnapshotKey) {
        sweep();
        List<SessionInfo> out = new ArrayList<>();
        sessions.values().stream()
                .filter(s -> s.project().equals(project))
                .sorted(Comparator.comparing(Session::createdAtMillis))
                .forEach(s -> out.add(new SessionInfo(s.id(), s.kind(), s.project(),
                        String.valueOf(s.params()), s.nextOffset(), -1, s.limit(),
                        !s.snapshotKey().equals(currentSnapshotKey), Instant.ofEpochMilli(s.createdAtMillis()).toString())));
        return out;
    }

    /**
     * Builds the paged envelope from an already-sliced item list; creates/advances a session when
     * paging is in progress (hasMore or offset>0). The caller slices deterministically
     * (search_source windows during the scan, the others sublist the full sorted result).
     */
    public <T> Page<T> envelope(String project, Kind kind, Map<String, Object> params, String snapshotKey,
            int offset, int limit, int total, List<T> slice) {
        return envelope(project, kind, params, snapshotKey, offset, limit, total, slice, Map.of());
    }

    /** As {@link #envelope(String, Kind, Map, String, int, int, int, List)}, with kind-specific counters. */
    public <T> Page<T> envelope(String project, Kind kind, Map<String, Object> params, String snapshotKey,
            int offset, int limit, int total, List<T> slice, Map<String, Object> stats) {
        boolean hasMore = offset + slice.size() < total;
        String searchId = null;
        String next = null;
        if (hasMore || offset > 0) {
            // Session weiterschreiben (auch auf der letzten Seite, damit ein weiterer Aufruf
            // offset=total und eine leere Seite liefert), aber next-Hinweis nur bei hasMore
            Session s = findOrCreate(project, kind, params, snapshotKey, offset, limit);
            searchId = s.id();
            advance(s.id(), slice.size());
            Session cur = sessions.get(s.id());
            int remaining = total - cur.nextOffset();
            if (hasMore && remaining > 0) {
                int n = Math.min(cur.limit(), remaining);
                next = "for the next " + n + " hits call search_next(\"" + cur.id() + "\", " + n + ")";
            }
        }
        return new Page<>(searchId, kind, project, offset, limit, total, hasMore, next, List.copyOf(slice),
                stats == null ? Map.of() : Map.copyOf(stats));
    }

    private Session findOrCreate(String project, Kind kind, Map<String, Object> params, String snapshotKey,
            int offset, int limit) {
        return sessions.values().stream()
                .filter(x -> x.project().equals(project) && x.kind() == kind
                        && x.params().equals(params) && x.snapshotKey().equals(snapshotKey)
                        && x.nextOffset() == offset)
                .findFirst().orElseGet(() -> create(project, kind, params, snapshotKey, limit));
    }

    private void sweep() {
        long now = System.currentTimeMillis();
        sessions.values().removeIf(s -> now - s.createdAtMillis() > s.ttlMillis());
    }

    /**
     * Snapshot key used for staleness checks: content root hash only — the sequence increments on
     * every refresh even without content changes, so it must NOT be part of the key (otherwise
     * every session would go stale immediately). Content-identical refreshes keep the key stable.
     */
    public static String snapshotKey(de.jare.rewisp.snapshot.SnapshotId id) {
        return id == null ? "none" : id.rootHash();
    }

    /** Compact params map for storage/replay; null values are skipped (Map.copyOf rejects nulls). */
    public static Map<String, Object> params(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (kv[i + 1] != null) m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }
}
