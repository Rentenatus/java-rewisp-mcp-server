/*
 * MIT License
 *
 * Copyright (c) 2026 Alejandro Ferreira
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package de.jare.rewisp;

import java.nio.file.FileSystemNotFoundException;
import java.util.zip.GZIPInputStream;

import de.jare.rewisp.model.ErrorType;


import de.jare.rewisp.model.ProjectLoadException;

import java.io.*;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.net.UnknownHostException;
import java.nio.file.*;
import java.util.Comparator;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.eclipse.jgit.api.Git;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@code ProjectLoader} class.
 *
 * @author Alejandro Ferreira
 */
public class ProjectLoader {

    private static final Logger LOG = LoggerFactory.getLogger(ProjectLoader.class);
    private static final Path TEMP_BASE;

    static {
        String tmp = System.getProperty("java.io.tmpdir");
        TEMP_BASE = Path.of(tmp, "java-mcp-projects");
        try {
            Files.createDirectories(TEMP_BASE);
            // N107: remove leftovers of crashed server processes (older than 24 h); a concurrently
            // running second instance only has fresh entries and is left alone
            long cutoff = System.currentTimeMillis() - 24L * 3600 * 1000;
            try (var stream = Files.list(TEMP_BASE)) {
                stream.filter(p -> {
                    try {
                        return Files.getLastModifiedTime(p).toMillis() < cutoff;
                    } catch (IOException e) {
                        return false;
                    }
                }).forEach(p -> {
                    try (var walk = Files.walk(p)) {
                        walk.sorted(Comparator.reverseOrder()).forEach(f -> {
                            try { Files.deleteIfExists(f); } catch (IOException ignored) { }
                        });
                    } catch (IOException ignored) { }
                });
            }
        } catch (IOException e) { throw new RuntimeException(e); }
    }

    /**
     * Basisverzeichnis, in dem Klone und Downloads entpackt werden. Ist implizit erlaubt
     * (AP-5.2), damit git/archive-Quellen bei gesetzter Allowlist nicht daran scheitern.
     */
    public static Path tempBase() {
        return TEMP_BASE;
    }

    /** Limits during extraction (zip bomb protection): total size and number of entries. */
    private static final long DEFAULT_MAX_EXTRACTED_BYTES = 2L * 1024 * 1024 * 1024;
    private static final int DEFAULT_MAX_ENTRIES = 200_000;

    private final long maxExtractedBytes;
    private final int maxEntries;

    public ProjectLoader() {
        this(DEFAULT_MAX_EXTRACTED_BYTES, DEFAULT_MAX_ENTRIES);
    }

    ProjectLoader(long maxExtractedBytes, int maxEntries) {
        this.maxExtractedBytes = maxExtractedBytes;
        this.maxEntries = maxEntries;
    }

    /** Counts extracted bytes/entries of an archive and aborts when the limits are exceeded. */
    private final class ExtractionBudget {
        private long bytes;
        private int entries;

        void entry() throws IOException {
            if (++entries > maxEntries) throw new IOException("Archive has more than " + maxEntries + " entries");
        }

        void bytes(int n) throws IOException {
            bytes += n;
            if (bytes > maxExtractedBytes) throw new IOException("Archive exceeds " + maxExtractedBytes + " extracted bytes");
        }
    }

/**
 * Resolves a source string (Git URL, local path, file:// URI, or archive) to a local project directory.
 */
    /**
     * Maps an MSYS/POSIX drive path ({@code /c/...}) on Windows to {@code C:\...} (N46);
     * returns the input unchanged on other platforms or when the pattern does not match.
     */
    static String toWindowsDrivePath(String source) {
        if (source != null && source.length() > 2 && source.charAt(0) == '/' && source.charAt(2) == '/'
                && Character.isLetter(source.charAt(1))
                && FileSystems.getDefault().getSeparator().equals("\\")) {
            return Character.toUpperCase(source.charAt(1)) + ":"
                    + source.substring(2).replace('/', '\\');
        }
        return source;
    }

    /**
     * N127: Fallbacks fuer POSIX-Pfade auf Windows, wenn der as-is-Pfad (aktuelles Drive) nicht
     * existiert: {@code ~/...} -> user.home; {@code /tmp/...} bzw. {@code /temp/...} ->
     * {@code %TEMP%}/{@code %TMP%} (Git-Bash/MSYS mappt /tmp dorthin). Liefert null, wenn kein
     * Kandidat existiert.
     */
    static Path findPosixFallback(String source) {
        if (source == null || !FileSystems.getDefault().getSeparator().equals("\\")) return null;
        String p = source.trim();
        if (p.startsWith("file:")) {
            try {
                p = Path.of(java.net.URI.create(p)).toString();
            } catch (IllegalArgumentException | FileSystemNotFoundException e) {
                return null;
            }
        }
        String norm = p.replace('\\', '/');
        if (norm.startsWith("~/")) {
            String home = System.getProperty("user.home");
            if (home != null) {
                Path cand = Path.of(home + norm.substring(1).replace('/', '\\')).normalize();
                if (Files.exists(cand)) return cand;
            }
        }
        String lower = norm.toLowerCase();
        if (lower.startsWith("/tmp/") || lower.startsWith("/temp/")) {
            String rest = norm.substring(norm.indexOf('/', 1)).replace('/', '\\');
            for (String env : new String[]{"TEMP", "TMP"}) {
                String base = System.getenv(env);
                if (base != null && !base.isBlank()) {
                    Path cand = Path.of(base + rest).normalize();
                    if (Files.exists(cand)) return cand;
                }
            }
        }
        return null;
    }

    public Path resolveSource(String source) throws ProjectLoadException {
        if (source == null || source.isBlank())
            throw new ProjectLoadException(ErrorType.INVALID_PARAMS, "source is required");

        source = source.trim();

        if (source.startsWith("http://") || source.startsWith("https://")) {
            // N70 (DR:M-15): remote sources bypass the local allowlist by design, so at least
            // block requests to private/loopback/link-local targets (SSRF) — see checkRemoteAllowed
            checkRemoteAllowed(source);
            if (isArchiveUrl(source)) {
                return downloadAndExtract(source);
            } else {
                return gitClone(source);
            }
        }

        Path localPath;
        if (source.startsWith("file:")) {
            try {
                localPath = Path.of(java.net.URI.create(source)).normalize().toAbsolutePath();
            } catch (IllegalArgumentException | FileSystemNotFoundException e) {
                throw new ProjectLoadException(ErrorType.INVALID_PARAMS, "Invalid file URI: " + source);
            }
        } else {
            // N46: MSYS/POSIX-Drive-Pfad (/c/...) auf Windows nativ akzeptieren
            localPath = Path.of(toWindowsDrivePath(source)).normalize().toAbsolutePath();
        }
        if (!Files.exists(localPath)) {
            // N127: POSIX-Pfade ohne Drive-Buchstaben (/tmp/..., ~/...) auf Windows nativ aufloesen
            Path fallback = findPosixFallback(source);
            if (fallback != null) {
                LOG.info("N127: source '{}' resolved via fallback to {}", source, fallback);
                localPath = fallback;
            }
        }
        if (!Files.exists(localPath))
            throw new ProjectLoadException(ErrorType.FILE_NOT_FOUND,
                    "Path not found: " + localPath + " (source: " + source + ")");

        if (Files.isRegularFile(localPath) && isArchiveFile(localPath)) {
            return extractArchive(localPath);
        }

        if (!Files.isDirectory(localPath))
            throw new ProjectLoadException(ErrorType.INVALID_PARAMS, "Path is not a directory: " + localPath);

        return localPath;
    }

/**
 * Recursively deletes a temporary project directory.
 */
    public void cleanup(Path dir) {
        if (dir == null) return;
        if (!dir.startsWith(TEMP_BASE) || dir.equals(TEMP_BASE)) return;
        // Das Projekt kann ein Wrapper-Unterordner einer Extraktion sein: die ganze Extraktion loeschen
        while (dir.getParent() != null && !dir.getParent().equals(TEMP_BASE)) {
            dir = dir.getParent();
        }
        try {
            try (var walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder())
                    .forEach(p -> {
                        try { Files.deleteIfExists(p); } catch (IOException e) { LOG.debug("Could not delete {}: {}", p, e.getMessage()); }
                    });
            }
            LOG.info("Cleaned up temp dir: {}", dir);
        } catch (IOException e) {
            LOG.warn("Failed to clean up {}: {}", dir, e.getMessage());
        }
    }

/**
 * Clones a Git repository into a temporary directory.
 */
    Path gitClone(String url) throws ProjectLoadException {
        checkRemoteAllowed(url);
        String repoName = extractRepoName(url);
        Path dest = TEMP_BASE.resolve(repoName + "_" + System.currentTimeMillis());
        LOG.info("Cloning {} into {}...", url, dest);
        try {
            Git.cloneRepository()
                .setURI(url)
                .setDirectory(dest.toFile())
                .setDepth(1) // nur der aktuelle Stand wird gebraucht, nicht die Historie
                // N69/N70: hard timeout (a hanging server must not block the global ProjectLock
                // forever) and no submodules by default (a remote .gitmodules must not pull
                // further repos); opt in via -Drewisp.cloneSubmodules=true
                .setTimeout(Integer.getInteger("rewisp.clone.timeoutSeconds", 120))
                .setCloneSubmodules(Boolean.getBoolean("rewisp.cloneSubmodules"))
                .call()
                .close();
            LOG.info("Clone complete: {}", dest);
            return dest;
        } catch (Exception e) {
            throw new ProjectLoadException(ErrorType.GIT_ERROR, "Failed to clone " + url + ": " + e.getMessage());
        }
    }

/**
 * Downloads an archive from a URL and extracts it.
 */
    private Path downloadAndExtract(String url) throws ProjectLoadException {
        Path tmpFile = TEMP_BASE.resolve("download_" + System.currentTimeMillis() + "_" + extractFileName(url));
        long maxBytes = Long.getLong("rewisp.download.maxBytes", 512L * 1024 * 1024);
        LOG.info("Downloading {} (max {} bytes) ...", url, maxBytes);
        try {
            // N69 (DR:M-14): connect/read timeouts + size cap — a hanging or huge download must
            // not block the global ProjectLock indefinitely
            URLConnection conn = new URL(url).openConnection();
            conn.setConnectTimeout(Integer.getInteger("rewisp.download.connectTimeoutMs", 15_000));
            conn.setReadTimeout(Integer.getInteger("rewisp.download.readTimeoutMs", 120_000));
            try (InputStream in = conn.getInputStream()) {
                copyCapped(in, tmpFile, maxBytes);
            }
            Path extracted = extractArchive(tmpFile);
            Files.deleteIfExists(tmpFile);
            return extracted;
        } catch (IOException e) {
            try { Files.deleteIfExists(tmpFile); } catch (IOException ignored) { LOG.debug("Could not delete {}: {}", tmpFile, ignored.getMessage()); }
            throw new ProjectLoadException(ErrorType.DOWNLOAD_ERROR, "Failed to download " + url + ": " + e.getMessage());
        }
    }

/**
 * Extracts an archive (zip, tar.gz, tar) into a temporary directory.
 */
    private Path extractArchive(Path archive) throws ProjectLoadException {
        String baseName = archive.getFileName().toString();
        int dot = baseName.indexOf('.');
        String name = dot > 0 ? baseName.substring(0, dot) : baseName;
        Path dest = TEMP_BASE.resolve(name + "_" + System.currentTimeMillis());

        LOG.info("Extracting {} into {}...", archive, dest);
        try {
            Files.createDirectories(dest);
            String nameLower = archive.toString().toLowerCase();

            if (nameLower.endsWith(".zip")) {
                extractZip(archive, dest);
            } else if (nameLower.endsWith(".tar.gz") || nameLower.endsWith(".tgz")) {
                extractTarGz(archive, dest);
            } else if (nameLower.endsWith(".tar")) {
                extractTar(archive, dest);
            } else {
                throw new ProjectLoadException(ErrorType.INVALID_PARAMS, "Unsupported archive format: " + archive);
            }

            return findSingleRoot(dest);
        } catch (ProjectLoadException e) {
            throw e;
        } catch (Exception e) {
            throw new ProjectLoadException(ErrorType.EXTRACT_ERROR, "Failed to extract " + archive + ": " + e.getMessage());
        }
    }

/**
 * Extracts a ZIP archive, guarding against zip-slip path traversal.
 */
    private void extractZip(Path zipFile, Path dest) throws IOException {
        ExtractionBudget budget = new ExtractionBudget();
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile.toFile()))) {
            ZipEntry entry;
            byte[] buf = new byte[8192];
            while ((entry = zis.getNextEntry()) != null) {
                budget.entry();
                Path out = dest.resolve(entry.getName()).normalize();
                if (!out.startsWith(dest)) throw new IOException("Zip slip: " + entry.getName());
                if (entry.isDirectory()) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    try (OutputStream os = Files.newOutputStream(out)) {
                        int n; while ((n = zis.read(buf)) > 0) { budget.bytes(n); os.write(buf, 0, n); }
                    }
                }
                zis.closeEntry();
            }
        }
    }

/**
 * Extracts a gzipped tar archive.
 */
    private void extractTarGz(Path tarFile, Path dest) throws IOException {
        try (InputStream fi = Files.newInputStream(tarFile);
             InputStream gzi = new GZIPInputStream(fi);
             org.apache.commons.compress.archivers.tar.TarArchiveInputStream tai =
                 new org.apache.commons.compress.archivers.tar.TarArchiveInputStream(gzi)) {
            extractTarStream(tai, dest);
        }
    }

/**
 * Extracts an uncompressed tar archive.
 */
    private void extractTar(Path tarFile, Path dest) throws IOException {
        try (InputStream fi = Files.newInputStream(tarFile);
             org.apache.commons.compress.archivers.tar.TarArchiveInputStream tai =
                 new org.apache.commons.compress.archivers.tar.TarArchiveInputStream(fi)) {
            extractTarStream(tai, dest);
        }
    }

/**
 * Extracts entries from a tar input stream, guarding against tar-slip.
 */
    private void extractTarStream(org.apache.commons.compress.archivers.tar.TarArchiveInputStream tai, Path dest) throws IOException {
        org.apache.commons.compress.archivers.ArchiveEntry entry;
        ExtractionBudget budget = new ExtractionBudget();
        byte[] buf = new byte[8192];
        while ((entry = tai.getNextEntry()) != null) {
            budget.entry();
            Path out = dest.resolve(entry.getName()).normalize();
            if (!out.startsWith(dest)) throw new IOException("Tar slip: " + entry.getName());
            if (entry.isDirectory()) {
                Files.createDirectories(out);
            } else {
                Files.createDirectories(out.getParent());
                try (OutputStream os = Files.newOutputStream(out)) {
                    int n; while ((n = tai.read(buf)) > 0) { budget.bytes(n); os.write(buf, 0, n); }
                }
            }
        }
    }

/**
 * If the extracted archive contains a single root directory, returns it.
 */
    private Path findSingleRoot(Path dest) throws IOException {
        try (var list = Files.list(dest)) {
            var entries = list.toList();
            // Genau ein Ordner und sonst nichts: das ist ein Wrapper-Ordner (z.B. "repo-main/")
            if (entries.size() == 1 && Files.isDirectory(entries.get(0))) {
                return entries.get(0);
            }
        }
        return dest;
    }

    private static final Pattern SSH_LIKE = Pattern.compile("^[^@/]+@([^:/]+):.*$");

    /**
     * N70 (DR:M-15): remote sources (http/https/git/ssh-like) bypass the local workspace
     * allowlist by design, so requests to loopback/private/link-local/multicast targets are
     * rejected here (SSRF protection, incl. cloud metadata endpoints). Opt out for local test
     * servers with {@code -Drewisp.remoteAllowPrivate=true}. DNS failures fail closed.
     * Non-remote sources (paths, file: URIs) are not checked here.
     */
    static void checkRemoteAllowed(String source) throws ProjectLoadException {
        if (Boolean.getBoolean("rewisp.remoteAllowPrivate")) return;
        String host = remoteHost(source);
        if (host == null) return; // no remote scheme → local path, not checked here
        if (host.equalsIgnoreCase("localhost") || host.endsWith(".localhost") || host.endsWith(".local")) {
            throw new ProjectLoadException(ErrorType.SECURITY_ERROR,
                    "Remote source to local host is not allowed: " + source
                            + " (set -Drewisp.remoteAllowPrivate=true for local test servers)");
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new ProjectLoadException(ErrorType.SECURITY_ERROR,
                    "Cannot resolve host of remote source (fail closed): " + host);
        }
        for (InetAddress addr : addresses) {
            if (addr.isAnyLocalAddress() || addr.isLoopbackAddress() || addr.isLinkLocalAddress()
                    || addr.isSiteLocalAddress() || addr.isMulticastAddress()) {
                throw new ProjectLoadException(ErrorType.SECURITY_ERROR,
                        "Remote source resolves to a private/loopback/link-local address (SSRF blocked): "
                                + host + " -> " + addr.getHostAddress()
                                + " (set -Drewisp.remoteAllowPrivate=true for local test servers)");
            }
        }
    }

    /** Extracts the host from a remote source (http/https/git URI or ssh-like {@code user@host:path}); null for local sources. */
    static String remoteHost(String source) {
        if (source == null) return null;
        String lower = source.toLowerCase();
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("git://")
                || lower.startsWith("ssh://")) {
            try {
                String host = URI.create(source).getHost();
                return host != null ? host : null;
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
        java.util.regex.Matcher m = SSH_LIKE.matcher(source);
        return m.matches() ? m.group(1) : null;
    }

    /**
     * N69 (DR:M-14): copies a stream to a file with a hard byte cap — aborts with IOException
     * when more than {@code maxBytes} would be written.
     */
    static void copyCapped(InputStream in, Path target, long maxBytes) throws IOException {
        long total = 0;
        try (OutputStream out = Files.newOutputStream(target)) { // CREATE + TRUNCATE_EXISTING + WRITE
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) {
                    throw new IOException("Download exceeds the limit of " + maxBytes + " bytes");
                }
                out.write(buf, 0, n);
            }
        }
    }

/**
 * Checks whether a URL points to an archive (zip, tar.gz, tgz, or tar).
 */
    static boolean isArchiveUrl(String url) {
        String lower = stripQuery(url).toLowerCase();
        return lower.endsWith(".zip") || lower.endsWith(".tar.gz") || lower.endsWith(".tgz") || lower.endsWith(".tar");
    }

/**
 * Checks whether a path has an archive file extension.
 */
    private boolean isArchiveFile(Path path) {
        String lower = path.toString().toLowerCase();
        return lower.endsWith(".zip") || lower.endsWith(".tar.gz") || lower.endsWith(".tgz") || lower.endsWith(".tar");
    }

/**
 * Extracts the repository name from a Git URL.
 */
    private String extractRepoName(String url) {
        if (url.endsWith(".git")) url = url.substring(0, url.length() - 4);
        int lastSlash = url.lastIndexOf('/');
        return lastSlash >= 0 ? url.substring(lastSlash + 1) : url;
    }

/**
 * Extracts the file name from a URL.
 */
    private String extractFileName(String url) {
        return fileNameOf(url);
    }

    /** File name of a URL without query string and fragment. */
    static String fileNameOf(String url) {
        String path = stripQuery(url);
        int lastSlash = path.lastIndexOf('/');
        return lastSlash >= 0 ? path.substring(lastSlash + 1) : path;
    }

    private static String stripQuery(String url) {
        int cut = url.length();
        for (char c : new char[] {'?', '#'}) {
            int i = url.indexOf(c);
            if (i >= 0 && i < cut) cut = i;
        }
        return url.substring(0, cut);
    }
}
