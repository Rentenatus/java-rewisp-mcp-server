package de.jare.rewisp.snapshot;

import java.util.TreeMap;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.nio.file.Path;

/**
 * SHA-256 content hashes for snapshot entries.
 *
 * <p><b>Role (ADR-004, AP-8.5):</b> exact change detection for dirty reporting and the
 * load/reload baseline — {@link DirtyChecker} compares disk state against the snapshot's
 * content hashes ({@code check_project_dirty}, baseline since AP-10.3) and the disk-refresh
 * probe (AP-10.2). Reading content is too expensive for a per-write lock, which is why the
 * write-safety lock uses metadata-only {@link de.jare.rewisp.model.Fingerprint}s instead.
 * The two mechanisms are deliberately not merged (SN:S-55, decision 2026-11-30).
 */
public final class ContentHasher {

    public String sha256(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    /**
     * Builds a root hash from all file hashes.
     * Sorted iteration for reproducibility.
     */
    public String rootHash(Map<Path, String> contentHashes) {
        // Pfade mit "/" normalisieren: derselbe Inhalt ergibt auf jedem Betriebssystem denselben Hash
        TreeMap<String, String> sorted = new TreeMap<>();
        contentHashes.forEach((p, h) -> sorted.put(p.toString().replace('\\', '/'), h));
        StringBuilder sb = new StringBuilder();
        sorted.forEach((p, h) -> sb.append(p).append(':').append(h).append('\n'));
        return sha256(sb.toString());
    }
}
