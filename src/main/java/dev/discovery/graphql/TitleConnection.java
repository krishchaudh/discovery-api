package dev.discovery.graphql;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;

public record TitleConnection(List<Edge> edges, PageInfo pageInfo) {
    static final int MAX_PAGE_SIZE = 50;
    private static final int FINGERPRINT_BYTES = 32;
    private static final int CURSOR_BYTES = Integer.BYTES + FINGERPRINT_BYTES;
    private static final Pattern CURSOR_FORMAT = Pattern.compile("[A-Za-z0-9_-]{48}");

    static void validatePageSize(int first) {
        if (first < 1 || first > MAX_PAGE_SIZE) {
            throw new InvalidInput("first must be between 1 and " + MAX_PAGE_SIZE);
        }
    }

    static TitleConnection page(String scope, List<String> ids, int first, String after) {
        byte[] fingerprint = fingerprint(scope, ids);
        int start = after == null ? 0 : decode(after, fingerprint, ids.size()) + 1;
        int end = Math.min(start + first, ids.size());
        var edges = new ArrayList<Edge>(end - start);
        for (int offset = start; offset < end; offset++) {
            edges.add(new Edge(encode(offset, fingerprint), ids.get(offset)));
        }
        String startCursor = edges.isEmpty() ? null : edges.getFirst().cursor();
        String endCursor = edges.isEmpty() ? null : edges.getLast().cursor();
        return new TitleConnection(List.copyOf(edges),
                new PageInfo(end < ids.size(), start > 0, startCursor, endCursor));
    }

    private static String encode(int offset, byte[] fingerprint) {
        byte[] bytes = ByteBuffer.allocate(CURSOR_BYTES).putInt(offset).put(fingerprint).array();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static int decode(String cursor, byte[] fingerprint, int resultCount) {
        if (!CURSOR_FORMAT.matcher(cursor).matches()) {
            throw new InvalidInput("after must be a cursor from this result set");
        }
        var buffer = ByteBuffer.wrap(Base64.getUrlDecoder().decode(cursor));
        int offset = buffer.getInt();
        var expected = new byte[FINGERPRINT_BYTES];
        buffer.get(expected);
        if (offset < 0 || offset >= resultCount || !Arrays.equals(fingerprint, expected)) {
            throw new InvalidInput("after must be a cursor from this result set");
        }
        return offset;
    }

    private static byte[] fingerprint(String scope, List<String> ids) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(scope.getBytes(StandardCharsets.UTF_8));
            for (String id : ids) {
                digest.update((byte) 0);
                digest.update(id.getBytes(StandardCharsets.UTF_8));
            }
            return digest.digest();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    public record Edge(String cursor, String titleId) {}

    public record PageInfo(boolean hasNextPage, boolean hasPreviousPage, String startCursor, String endCursor) {}
}
