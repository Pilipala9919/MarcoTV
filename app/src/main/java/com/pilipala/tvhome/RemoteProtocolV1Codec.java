// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Pure JVM (zero Android/third-party dependency) codec for frozen PROTOCOL_MARCO_APP_V1:
 * 4-byte big-endian length-prefixed framing, strict RFC 8259 JSON (no duplicate keys, depth <= 8,
 * finite numbers only, strict UTF-8), canonical payload digests, and pairing URI validation.
 */
final class RemoteProtocolV1Codec {
    static final int PROTOCOL_VERSION = 1;
    static final int MIN_FRAME_BYTES = 2;
    static final int MAX_FRAME_BYTES = 16384;
    static final int MAX_JSON_DEPTH = 8;
    static final int MAX_PAIR_URI_LEN = 512;
    static final int MAX_TEXT_UTF8_BYTES = 4096;
    static final int MAX_PAIRED_CLIENTS = 8;
    static final int MAX_PAIR_FAILURES = 5;
    static final int DEDUP_CACHE_SIZE = 64;
    static final int MAX_COMMANDS_PER_SEC = 12;
    static final int DEFAULT_HEARTBEAT_MS = 5000;
    static final int DEFAULT_IDLE_TIMEOUT_MS = 15000;
    static final int DEFAULT_PAIR_WINDOW_MS = 120000;
    static final int DEFAULT_DEADLINE_MS = 1500;
    static final int MAX_DEADLINE_MS = 5000;

    static final Set<String> VALID_APPS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("marcotv", "marcomovie")));
    static final Set<String> VALID_CLIENT_PLATFORMS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("ios", "android", "harmonyos", "cli")));
    static final Set<String> VALID_SURFACES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("cards", "browse", "search", "input", "player", "live", "blocked")));
    static final Set<String> VALID_INPUT_KINDS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("search", "text", "url", "multiline", "pin", "password")));
    static final Set<String> VALID_DIRS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("up", "down", "left", "right")));
    static final Set<String> VALID_ACTIONS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("confirm", "back", "home", "menu")));
    static final Set<String> VALID_MEDIA_OPS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("play", "pause", "toggle", "seekTo", "seekDelta", "setSpeed")));

    private static final Set<String> PAIR_KEYS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("deviceId", "app", "host", "port", "fp", "ticket")));

    private static final Pattern UUID_RE = Pattern.compile(
            "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
    private static final Pattern FP_RE = Pattern.compile("^[0-9a-f]{64}$");
    private static final Pattern TOKEN32_RE = Pattern.compile("^[A-Za-z0-9_-]{43}$");
    private static final Pattern PORT_RE = Pattern.compile("^[1-9][0-9]{0,4}$");
    private static final Pattern SEQ_RE = Pattern.compile("^[1-9][0-9]{0,19}$");
    private static final BigInteger UINT64_MAX = new BigInteger("18446744073709551615");

    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final char[] B64URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();
    private static final int[] B64URL_REV = new int[128];
    static {
        Arrays.fill(B64URL_REV, -1);
        for (int i = 0; i < B64URL.length; i++) {
            B64URL_REV[B64URL[i]] = i;
        }
    }

    private static final SecureRandom RNG = new SecureRandom();

    private RemoteProtocolV1Codec() {}

    static final class ProtocolException extends Exception {
        final String code;

        ProtocolException(String code, String message) {
            super(message == null || message.isEmpty() ? code : message);
            this.code = code;
        }
    }

    static final class PairingUri {
        final String deviceId;
        final String app;
        final String host;
        final int port;
        final String fp;
        final String ticket;

        PairingUri(String deviceId, String app, String host, int port, String fp, String ticket) {
            this.deviceId = deviceId;
            this.app = app;
            this.host = host;
            this.port = port;
            this.fp = fp;
            this.ticket = ticket;
        }
    }

    static final class DecodedFrame {
        final Map<String, Object> object;
        final byte[] remaining;

        DecodedFrame(Map<String, Object> object, byte[] remaining) {
            this.object = object;
            this.remaining = remaining;
        }
    }

    static boolean isValidUuid(Object value) {
        return value instanceof String && UUID_RE.matcher((String) value).matches();
    }

    static boolean isValidFp(Object value) {
        return value instanceof String && FP_RE.matcher((String) value).matches();
    }

    static boolean isValidToken32(Object value) {
        if (!(value instanceof String)) return false;
        String s = (String) value;
        if (!TOKEN32_RE.matcher(s).matches()) return false;
        byte[] raw = decodeBase64UrlNoPad(s);
        return raw != null && raw.length == 32;
    }

    static String generateToken32() {
        byte[] buf = new byte[32];
        RNG.nextBytes(buf);
        return encodeBase64UrlNoPad(buf);
    }

    static String generateHex(int byteCount) {
        byte[] buf = new byte[byteCount];
        RNG.nextBytes(buf);
        return toHex(buf);
    }

    static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return toHex(md.digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    static String sha256HexAscii(String ascii) {
        return sha256Hex(ascii.getBytes(StandardCharsets.US_ASCII));
    }

    static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }

    static String toHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }

    static byte[] hexToBytes(String hex) throws ProtocolException {
        if (hex == null || (hex.length() & 1) != 0) {
            throw new ProtocolException("invalid_payload", "odd hex length");
        }
        int len = hex.length() / 2;
        byte[] out = new byte[len];
        for (int i = 0; i < len; i++) {
            int hi = Character.digit(hex.charAt(i * 2), 16);
            int lo = Character.digit(hex.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new ProtocolException("invalid_payload", "invalid hex char");
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    static String encodeBase64UrlNoPad(byte[] data) {
        StringBuilder sb = new StringBuilder((data.length * 4 + 2) / 3);
        int i = 0;
        while (i + 3 <= data.length) {
            int n = ((data[i] & 0xFF) << 16) | ((data[i + 1] & 0xFF) << 8) | (data[i + 2] & 0xFF);
            sb.append(B64URL[(n >>> 18) & 0x3F]);
            sb.append(B64URL[(n >>> 12) & 0x3F]);
            sb.append(B64URL[(n >>> 6) & 0x3F]);
            sb.append(B64URL[n & 0x3F]);
            i += 3;
        }
        int rem = data.length - i;
        if (rem == 1) {
            int n = (data[i] & 0xFF) << 16;
            sb.append(B64URL[(n >>> 18) & 0x3F]);
            sb.append(B64URL[(n >>> 12) & 0x3F]);
        } else if (rem == 2) {
            int n = ((data[i] & 0xFF) << 16) | ((data[i + 1] & 0xFF) << 8);
            sb.append(B64URL[(n >>> 18) & 0x3F]);
            sb.append(B64URL[(n >>> 12) & 0x3F]);
            sb.append(B64URL[(n >>> 6) & 0x3F]);
        }
        return sb.toString();
    }

    static byte[] decodeBase64UrlNoPad(String s) {
        if (s == null) return null;
        int len = s.length();
        int mod = len % 4;
        if (mod == 1) return null;
        int outLen = (len / 4) * 3 + (mod == 2 ? 1 : mod == 3 ? 2 : 0);
        byte[] out = new byte[outLen];
        int inIdx = 0;
        int outIdx = 0;
        while (inIdx + 4 <= len) {
            int c0 = b64Val(s.charAt(inIdx++));
            int c1 = b64Val(s.charAt(inIdx++));
            int c2 = b64Val(s.charAt(inIdx++));
            int c3 = b64Val(s.charAt(inIdx++));
            if ((c0 | c1 | c2 | c3) < 0) return null;
            int n = (c0 << 18) | (c1 << 12) | (c2 << 6) | c3;
            out[outIdx++] = (byte) (n >>> 16);
            out[outIdx++] = (byte) (n >>> 8);
            out[outIdx++] = (byte) n;
        }
        if (mod == 2) {
            int c0 = b64Val(s.charAt(inIdx++));
            int c1 = b64Val(s.charAt(inIdx));
            if ((c0 | c1) < 0) return null;
            int n = (c0 << 18) | (c1 << 12);
            out[outIdx] = (byte) (n >>> 16);
        } else if (mod == 3) {
            int c0 = b64Val(s.charAt(inIdx++));
            int c1 = b64Val(s.charAt(inIdx++));
            int c2 = b64Val(s.charAt(inIdx));
            if ((c0 | c1 | c2) < 0) return null;
            int n = (c0 << 18) | (c1 << 12) | (c2 << 6);
            out[outIdx++] = (byte) (n >>> 16);
            out[outIdx] = (byte) (n >>> 8);
        }
        return out;
    }

    private static int b64Val(char ch) {
        return ch < 128 ? B64URL_REV[ch] : -1;
    }

    static BigInteger parseSeq(Object value) throws ProtocolException {
        if (!(value instanceof String)) {
            throw new ProtocolException("invalid_payload", "seq must be a positive uint64 decimal string");
        }
        String s = (String) value;
        if (!SEQ_RE.matcher(s).matches()) {
            throw new ProtocolException("invalid_payload", "seq syntax invalid");
        }
        BigInteger n = new BigInteger(s);
        if (n.compareTo(UINT64_MAX) > 0) {
            throw new ProtocolException("invalid_payload", "seq exceeds uint64 max");
        }
        return n;
    }

    // ---- Framing ----

    static byte[] encodeFrame(Map<String, Object> obj) throws ProtocolException {
        if (obj == null) {
            throw new ProtocolException("top_level_not_object", "frame object must not be null");
        }
        checkDepth(obj, 0);
        String json = encodeJson(obj, false);
        byte[] raw = json.getBytes(StandardCharsets.UTF_8);
        if (raw.length < MIN_FRAME_BYTES || raw.length > MAX_FRAME_BYTES) {
            throw new ProtocolException("frame_length_out_of_range", "encoded frame length out of bounds: " + raw.length);
        }
        byte[] out = new byte[4 + raw.length];
        out[0] = (byte) ((raw.length >>> 24) & 0xFF);
        out[1] = (byte) ((raw.length >>> 16) & 0xFF);
        out[2] = (byte) ((raw.length >>> 8) & 0xFF);
        out[3] = (byte) (raw.length & 0xFF);
        System.arraycopy(raw, 0, out, 4, raw.length);
        return out;
    }

    static DecodedFrame decodeFrameBytes(byte[] data) throws ProtocolException {
        if (data == null || data.length < 4) {
            throw new ProtocolException("truncated_frame", "incomplete 4-byte length header");
        }
        long length = ((long) (data[0] & 0xFF) << 24)
                | ((long) (data[1] & 0xFF) << 16)
                | ((long) (data[2] & 0xFF) << 8)
                | (long) (data[3] & 0xFF);
        if (length < MIN_FRAME_BYTES || length > MAX_FRAME_BYTES) {
            throw new ProtocolException("frame_length_out_of_range", "frame length out of bounds: " + length);
        }
        int len = (int) length;
        if (data.length < 4 + len) {
            throw new ProtocolException("truncated_frame", "expected " + len + " bytes, got " + (data.length - 4));
        }
        byte[] payload = Arrays.copyOfRange(data, 4, 4 + len);
        byte[] rest = Arrays.copyOfRange(data, 4 + len, data.length);
        return new DecodedFrame(decodeStrictJson(payload), rest);
    }

    static Map<String, Object> readFrame(InputStream in) throws IOException, ProtocolException {
        byte[] header = readExact(in, 4, true);
        long length = ((long) (header[0] & 0xFF) << 24)
                | ((long) (header[1] & 0xFF) << 16)
                | ((long) (header[2] & 0xFF) << 8)
                | (long) (header[3] & 0xFF);
        if (length < MIN_FRAME_BYTES || length > MAX_FRAME_BYTES) {
            throw new ProtocolException("frame_length_out_of_range", "frame length out of bounds: " + length);
        }
        byte[] body = readExact(in, (int) length, false);
        return decodeStrictJson(body);
    }

    static void writeFrame(OutputStream out, Map<String, Object> obj) throws IOException, ProtocolException {
        byte[] frame = encodeFrame(obj);
        out.write(frame);
        out.flush();
    }

    private static byte[] readExact(InputStream in, int n, boolean allowCleanEofAtZero)
            throws IOException, ProtocolException {
        byte[] buf = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(buf, off, n - off);
            if (r < 0) {
                if (off == 0 && allowCleanEofAtZero) {
                    throw new EOFException("connection closed cleanly");
                }
                throw new ProtocolException("truncated_frame", "EOF after " + off + "/" + n + " bytes");
            }
            off += r;
        }
        return buf;
    }

    // ---- Strict RFC 8259 JSON ----

    static Map<String, Object> decodeStrictJson(byte[] raw) throws ProtocolException {
        String text = decodeStrictUtf8(raw);
        StrictJsonParser parser = new StrictJsonParser(text);
        Object parsed = parser.parseRoot();
        if (!(parsed instanceof Map)) {
            throw new ProtocolException("top_level_not_object", "top-level JSON payload must be an object");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) parsed;
        return map;
    }

    private static String decodeStrictUtf8(byte[] raw) throws ProtocolException {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            CharBuffer cb = decoder.decode(ByteBuffer.wrap(raw));
            return cb.toString();
        } catch (CharacterCodingException e) {
            throw new ProtocolException("invalid_utf8", "invalid UTF-8 bytes");
        }
    }

    static String canonicalPayloadDigest(String msgType, Map<String, Object> payload) throws ProtocolException {
        Map<String, Object> wrapper = new LinkedHashMap<>();
        wrapper.put("payload", payload);
        wrapper.put("type", msgType);
        String encoded = encodeJson(wrapper, true);
        return sha256Hex(encoded.getBytes(StandardCharsets.UTF_8));
    }

    static String encodeJson(Object value, boolean sortKeys) throws ProtocolException {
        StringBuilder sb = new StringBuilder();
        writeJsonValue(sb, value, sortKeys, 0);
        return sb.toString();
    }

    private static void checkDepth(Object value, int current) throws ProtocolException {
        if (value instanceof Map) {
            int next = current + 1;
            if (next > MAX_JSON_DEPTH) {
                throw new ProtocolException("depth_limit_exceeded", "JSON depth exceeds " + MAX_JSON_DEPTH);
            }
            for (Object v : ((Map<?, ?>) value).values()) {
                checkDepth(v, next);
            }
        } else if (value instanceof List) {
            int next = current + 1;
            if (next > MAX_JSON_DEPTH) {
                throw new ProtocolException("depth_limit_exceeded", "JSON depth exceeds " + MAX_JSON_DEPTH);
            }
            for (Object item : (List<?>) value) {
                checkDepth(item, next);
            }
        }
    }

    private static void writeJsonValue(StringBuilder sb, Object value, boolean sortKeys, int depth)
            throws ProtocolException {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof Boolean) {
            sb.append(((Boolean) value) ? "true" : "false");
        } else if (value instanceof Integer || value instanceof Long) {
            sb.append(((Number) value).longValue());
        } else if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                throw new ProtocolException("invalid_json", "non-finite JSON number not allowed");
            }
            if (d == Math.rint(d) && Math.abs(d) < 1e15) {
                sb.append(d);
            } else {
                sb.append(Double.toString(d));
            }
        } else if (value instanceof String) {
            writeJsonString(sb, (String) value);
        } else if (value instanceof Map) {
            int nextDepth = depth + 1;
            if (nextDepth > MAX_JSON_DEPTH) {
                throw new ProtocolException("depth_limit_exceeded", "JSON depth exceeds " + MAX_JSON_DEPTH);
            }
            Map<?, ?> rawMap = (Map<?, ?>) value;
            Map<String, Object> entries;
            if (sortKeys) {
                entries = new TreeMap<>();
                for (Map.Entry<?, ?> e : rawMap.entrySet()) {
                    entries.put(String.valueOf(e.getKey()), e.getValue());
                }
            } else {
                entries = new LinkedHashMap<>();
                for (Map.Entry<?, ?> e : rawMap.entrySet()) {
                    entries.put(String.valueOf(e.getKey()), e.getValue());
                }
            }
            sb.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> e : entries.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                writeJsonString(sb, e.getKey());
                sb.append(':');
                writeJsonValue(sb, e.getValue(), sortKeys, nextDepth);
            }
            sb.append('}');
        } else if (value instanceof List) {
            int nextDepth = depth + 1;
            if (nextDepth > MAX_JSON_DEPTH) {
                throw new ProtocolException("depth_limit_exceeded", "JSON depth exceeds " + MAX_JSON_DEPTH);
            }
            sb.append('[');
            boolean first = true;
            for (Object item : (List<?>) value) {
                if (!first) sb.append(',');
                first = false;
                writeJsonValue(sb, item, sortKeys, nextDepth);
            }
            sb.append(']');
        } else {
            throw new ProtocolException("invalid_json", "unsupported JSON type: " + value.getClass().getName());
        }
    }

    private static void writeJsonString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }

    private static final class StrictJsonParser {
        private final String s;
        private final int len;
        private int pos;

        StrictJsonParser(String s) {
            this.s = s;
            this.len = s.length();
        }

        Object parseRoot() throws ProtocolException {
            skipWs();
            if (pos >= len) {
                throw new ProtocolException("invalid_json", "empty JSON");
            }
            Object val = parseValue(0);
            skipWs();
            if (pos != len) {
                throw new ProtocolException("invalid_json", "trailing characters in JSON");
            }
            return val;
        }

        private Object parseValue(int depth) throws ProtocolException {
            skipWs();
            if (pos >= len) {
                throw new ProtocolException("invalid_json", "unexpected EOF");
            }
            char c = s.charAt(pos);
            if (c == '{') return parseObject(depth);
            if (c == '[') return parseArray(depth);
            if (c == '"') return parseString();
            if (c == 't') return parseLiteral("true", Boolean.TRUE);
            if (c == 'f') return parseLiteral("false", Boolean.FALSE);
            if (c == 'n') return parseLiteral("null", null);
            if (c == '-' || (c >= '0' && c <= '9')) return parseNumber();
            throw new ProtocolException("invalid_json", "unexpected token at " + pos);
        }

        private Map<String, Object> parseObject(int depth) throws ProtocolException {
            int nextDepth = depth + 1;
            if (nextDepth > MAX_JSON_DEPTH) {
                throw new ProtocolException("depth_limit_exceeded", "JSON depth exceeds " + MAX_JSON_DEPTH);
            }
            pos++; // '{'
            skipWs();
            LinkedHashMap<String, Object> out = new LinkedHashMap<>();
            if (pos < len && s.charAt(pos) == '}') {
                pos++;
                return out;
            }
            while (true) {
                skipWs();
                if (pos >= len || s.charAt(pos) != '"') {
                    throw new ProtocolException("invalid_json", "expected object key string");
                }
                String key = parseString();
                if (out.containsKey(key)) {
                    throw new ProtocolException("duplicate_key", "duplicate JSON key: " + key);
                }
                skipWs();
                if (pos >= len || s.charAt(pos) != ':') {
                    throw new ProtocolException("invalid_json", "expected ':' after key");
                }
                pos++;
                Object val = parseValue(nextDepth);
                out.put(key, val);
                skipWs();
                if (pos >= len) {
                    throw new ProtocolException("invalid_json", "unterminated object");
                }
                char sep = s.charAt(pos);
                if (sep == '}') {
                    pos++;
                    return out;
                }
                if (sep != ',') {
                    throw new ProtocolException("invalid_json", "expected ',' or '}' in object");
                }
                pos++;
            }
        }

        private List<Object> parseArray(int depth) throws ProtocolException {
            int nextDepth = depth + 1;
            if (nextDepth > MAX_JSON_DEPTH) {
                throw new ProtocolException("depth_limit_exceeded", "JSON depth exceeds " + MAX_JSON_DEPTH);
            }
            pos++; // '['
            skipWs();
            ArrayList<Object> out = new ArrayList<>();
            if (pos < len && s.charAt(pos) == ']') {
                pos++;
                return out;
            }
            while (true) {
                out.add(parseValue(nextDepth));
                skipWs();
                if (pos >= len) {
                    throw new ProtocolException("invalid_json", "unterminated array");
                }
                char sep = s.charAt(pos);
                if (sep == ']') {
                    pos++;
                    return out;
                }
                if (sep != ',') {
                    throw new ProtocolException("invalid_json", "expected ',' or ']' in array");
                }
                pos++;
            }
        }

        private String parseString() throws ProtocolException {
            pos++; // '"'
            StringBuilder sb = new StringBuilder();
            while (pos < len) {
                char c = s.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c < 0x20) {
                    throw new ProtocolException("invalid_json", "unescaped control character");
                }
                if (c == '\\') {
                    if (pos >= len) throw new ProtocolException("invalid_json", "unterminated escape");
                    char esc = s.charAt(pos++);
                    switch (esc) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u': {
                            char u = parseHex4();
                            if (Character.isHighSurrogate(u)) {
                                if (pos + 6 > len || s.charAt(pos) != '\\' || s.charAt(pos + 1) != 'u') {
                                    throw new ProtocolException("invalid_utf8", "unpaired high surrogate");
                                }
                                pos += 2;
                                char low = parseHex4();
                                if (!Character.isLowSurrogate(low)) {
                                    throw new ProtocolException("invalid_utf8", "invalid surrogate pair");
                                }
                                sb.append(u).append(low);
                            } else if (Character.isLowSurrogate(u)) {
                                throw new ProtocolException("invalid_utf8", "unpaired low surrogate");
                            } else {
                                sb.append(u);
                            }
                            break;
                        }
                        default:
                            throw new ProtocolException("invalid_json", "invalid escape char");
                    }
                } else {
                    if (Character.isHighSurrogate(c)) {
                        if (pos >= len || !Character.isLowSurrogate(s.charAt(pos))) {
                            throw new ProtocolException("invalid_utf8", "unpaired high surrogate in string");
                        }
                        sb.append(c).append(s.charAt(pos++));
                    } else if (Character.isLowSurrogate(c)) {
                        throw new ProtocolException("invalid_utf8", "unpaired low surrogate in string");
                    } else {
                        sb.append(c);
                    }
                }
            }
            throw new ProtocolException("invalid_json", "unterminated string");
        }

        private char parseHex4() throws ProtocolException {
            if (pos + 4 > len) {
                throw new ProtocolException("invalid_json", "incomplete unicode escape");
            }
            int code = 0;
            for (int i = 0; i < 4; i++) {
                int d = Character.digit(s.charAt(pos++), 16);
                if (d < 0) {
                    throw new ProtocolException("invalid_json", "invalid hex in unicode escape");
                }
                code = (code << 4) | d;
            }
            return (char) code;
        }

        private Object parseLiteral(String expected, Object value) throws ProtocolException {
            if (pos + expected.length() > len || !s.startsWith(expected, pos)) {
                throw new ProtocolException("invalid_json", "invalid literal");
            }
            pos += expected.length();
            return value;
        }

        private Number parseNumber() throws ProtocolException {
            int start = pos;
            if (s.charAt(pos) == '-') {
                pos++;
                if (pos >= len) throw new ProtocolException("invalid_json", "lone minus sign");
            }
            char first = s.charAt(pos);
            if (first == '0') {
                pos++;
                if (pos < len && s.charAt(pos) >= '0' && s.charAt(pos) <= '9') {
                    throw new ProtocolException("invalid_json", "leading zero not allowed");
                }
            } else if (first >= '1' && first <= '9') {
                pos++;
                while (pos < len && s.charAt(pos) >= '0' && s.charAt(pos) <= '9') pos++;
            } else {
                throw new ProtocolException("invalid_json", "expected digit");
            }
            boolean isFloat = false;
            if (pos < len && s.charAt(pos) == '.') {
                isFloat = true;
                pos++;
                if (pos >= len || s.charAt(pos) < '0' || s.charAt(pos) > '9') {
                    throw new ProtocolException("invalid_json", "expected fraction digit");
                }
                while (pos < len && s.charAt(pos) >= '0' && s.charAt(pos) <= '9') pos++;
            }
            if (pos < len && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                isFloat = true;
                pos++;
                if (pos < len && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) pos++;
                if (pos >= len || s.charAt(pos) < '0' || s.charAt(pos) > '9') {
                    throw new ProtocolException("invalid_json", "expected exponent digit");
                }
                while (pos < len && s.charAt(pos) >= '0' && s.charAt(pos) <= '9') pos++;
            }
            String token = s.substring(start, pos);
            try {
                if (!isFloat) {
                    return Long.parseLong(token);
                }
                double d = Double.parseDouble(token);
                if (Double.isNaN(d) || Double.isInfinite(d)) {
                    throw new ProtocolException("invalid_json", "non-finite number");
                }
                return d;
            } catch (NumberFormatException e) {
                throw new ProtocolException("invalid_json", "number out of range");
            }
        }

        private void skipWs() {
            while (pos < len) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') pos++;
                else break;
            }
        }
    }

    // ---- Pairing URI ----

    static PairingUri parsePairingUri(String uri, boolean allowLoopback) throws ProtocolException {
        if (uri == null) {
            throw new ProtocolException("invalid_uri", "URI must not be null");
        }
        if (uri.getBytes(StandardCharsets.UTF_8).length > MAX_PAIR_URI_LEN) {
            throw new ProtocolException("invalid_uri", "URI exceeds " + MAX_PAIR_URI_LEN + " bytes");
        }
        if (uri.indexOf('#') >= 0) {
            throw new ProtocolException("invalid_uri", "fragment is forbidden");
        }
        int schemeSep = uri.indexOf("://");
        if (schemeSep <= 0) {
            throw new ProtocolException("invalid_scheme", "missing scheme");
        }
        String scheme = uri.substring(0, schemeSep);
        if (!"marco-remote".equals(scheme)) {
            throw new ProtocolException("invalid_scheme", "unexpected scheme: " + scheme);
        }
        String rest = uri.substring(schemeSep + 3);
        int qIdx = rest.indexOf('?');
        String authorityAndPath = qIdx >= 0 ? rest.substring(0, qIdx) : rest;
        String query = qIdx >= 0 ? rest.substring(qIdx + 1) : "";
        if (authorityAndPath.indexOf('@') >= 0) {
            throw new ProtocolException("invalid_uri", "userinfo is forbidden");
        }
        if (!"pair/v1".equals(authorityAndPath)) {
            throw new ProtocolException("invalid_uri", "expected marco-remote://pair/v1");
        }

        LinkedHashMap<String, String> params = new LinkedHashMap<>();
        if (!query.isEmpty()) {
            String[] pairs = query.split("&", -1);
            for (String pair : pairs) {
                int eq = pair.indexOf('=');
                if (eq <= 0) {
                    throw new ProtocolException("invalid_uri", "malformed query pair");
                }
                String key = decodeQueryComponent(pair.substring(0, eq));
                String val = decodeQueryComponent(pair.substring(eq + 1));
                if (!PAIR_KEYS.contains(key)) {
                    throw new ProtocolException("unknown_param", "unknown query parameter: " + key);
                }
                if (params.containsKey(key)) {
                    throw new ProtocolException("duplicate_param", "duplicate query parameter: " + key);
                }
                params.put(key, val);
            }
        }
        for (String required : PAIR_KEYS) {
            if (!params.containsKey(required)) {
                throw new ProtocolException("missing_param", "missing required parameter: " + required);
            }
        }

        String deviceId = params.get("deviceId");
        if (!isValidUuid(deviceId)) {
            throw new ProtocolException("invalid_device_id", "deviceId must be a lowercase UUID");
        }
        String app = params.get("app");
        if (!VALID_APPS.contains(app)) {
            throw new ProtocolException("invalid_app", "unsupported app: " + app);
        }
        String host = validateHostIp(params.get("host"), allowLoopback);
        String portStr = params.get("port");
        if (!PORT_RE.matcher(portStr).matches()) {
            throw new ProtocolException("invalid_port", "invalid port syntax: " + portStr);
        }
        int port = Integer.parseInt(portStr);
        if (port < 1 || port > 65535) {
            throw new ProtocolException("invalid_port", "port out of range: " + port);
        }
        String fp = params.get("fp");
        if (!isValidFp(fp)) {
            throw new ProtocolException("invalid_fp", "fp must be 64 lowercase hex characters");
        }
        String ticket = params.get("ticket");
        if (!isValidToken32(ticket)) {
            throw new ProtocolException("invalid_ticket", "ticket must be a 43-char base64url 32-byte token");
        }
        return new PairingUri(deviceId, app, host, port, fp, ticket);
    }

    static String buildPairingUri(
            String deviceId,
            String app,
            String host,
            int port,
            String fp,
            String ticket,
            boolean allowLoopback) throws ProtocolException {
        String uri = "marco-remote://pair/v1?deviceId=" + deviceId
                + "&app=" + app
                + "&host=" + host
                + "&port=" + port
                + "&fp=" + fp
                + "&ticket=" + ticket;
        parsePairingUri(uri, allowLoopback);
        return uri;
    }

    private static String decodeQueryComponent(String raw) throws ProtocolException {
        try {
            return URLDecoder.decode(raw, "UTF-8");
        } catch (Exception e) {
            throw new ProtocolException("invalid_uri", "invalid percent-encoding");
        }
    }

    static String validateHostIp(String host, boolean allowLoopback) throws ProtocolException {
        if (host == null || host.isEmpty() || host.indexOf('%') >= 0) {
            throw new ProtocolException("invalid_host", "empty or scoped host not allowed");
        }
        byte[] ipv4 = parseIpv4Literal(host);
        if (ipv4 != null) {
            int b0 = ipv4[0] & 0xFF;
            int b1 = ipv4[1] & 0xFF;
            if (b0 == 127) {
                if (allowLoopback) return b0 + "." + b1 + "." + (ipv4[2] & 0xFF) + "." + (ipv4[3] & 0xFF);
                throw new ProtocolException("invalid_host", "loopback disallowed outside test mode");
            }
            // Reject unspecified (0.0.0.0/8), multicast (224.0.0.0/4), reserved (240.0.0.0/4)
            if (b0 == 0 || b0 >= 224) {
                throw new ProtocolException("invalid_host", "disallowed IPv4 class");
            }
            boolean rfc1918 = (b0 == 10)
                    || (b0 == 172 && b1 >= 16 && b1 <= 31)
                    || (b0 == 192 && b1 == 168);
            boolean linkLocal = (b0 == 169 && b1 == 254);
            if (rfc1918 || linkLocal) {
                return b0 + "." + b1 + "." + (ipv4[2] & 0xFF) + "." + (ipv4[3] & 0xFF);
            }
            throw new ProtocolException("invalid_host", "public IPv4 disallowed in LAN pair URI");
        }
        if (host.indexOf(':') >= 0 && isPlausibleIpv6Literal(host)) {
            try {
                InetAddress addr = InetAddress.getByName("[" + host + "]");
                if (!(addr instanceof Inet6Address)) {
                    throw new ProtocolException("invalid_host", "not an IPv6 literal");
                }
                byte[] b = addr.getAddress();
                if (addr.isLoopbackAddress()) {
                    if (allowLoopback) return canonicalIpv6(b);
                    throw new ProtocolException("invalid_host", "IPv6 loopback disallowed outside test mode");
                }
                if (addr.isMulticastAddress() || addr.isAnyLocalAddress()) {
                    throw new ProtocolException("invalid_host", "disallowed IPv6 class");
                }
                int b0 = b[0] & 0xFF;
                int b1 = b[1] & 0xFF;
                boolean ula = (b0 & 0xFE) == 0xFC;
                boolean linkLocal = b0 == 0xFE && (b1 & 0xC0) == 0x80;
                if (ula || linkLocal) {
                    return canonicalIpv6(b);
                }
                throw new ProtocolException("invalid_host", "public IPv6 disallowed in LAN pair URI");
            } catch (ProtocolException e) {
                throw e;
            } catch (Exception e) {
                throw new ProtocolException("invalid_host", "invalid IPv6 literal");
            }
        }
        throw new ProtocolException("invalid_host", "host must be an IP literal");
    }

    static boolean isAllowedLanAddress(InetAddress addr, boolean allowLoopback) {
        if (addr == null) return false;
        if (addr.isLoopbackAddress()) return allowLoopback;
        if (addr.isMulticastAddress() || addr.isAnyLocalAddress()) return false;
        if (addr instanceof Inet4Address) {
            byte[] b = addr.getAddress();
            int b0 = b[0] & 0xFF;
            int b1 = b[1] & 0xFF;
            return b0 == 10
                    || (b0 == 172 && b1 >= 16 && b1 <= 31)
                    || (b0 == 192 && b1 == 168)
                    || (b0 == 169 && b1 == 254);
        }
        if (addr instanceof Inet6Address) {
            byte[] b = addr.getAddress();
            int b0 = b[0] & 0xFF;
            int b1 = b[1] & 0xFF;
            return ((b0 & 0xFE) == 0xFC) || (b0 == 0xFE && (b1 & 0xC0) == 0x80);
        }
        return false;
    }

    private static byte[] parseIpv4Literal(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) return null;
        byte[] out = new byte[4];
        for (int i = 0; i < 4; i++) {
            String p = parts[i];
            if (p.isEmpty() || p.length() > 3) return null;
            if (p.length() > 1 && p.charAt(0) == '0') return null;
            int v = 0;
            for (int j = 0; j < p.length(); j++) {
                char c = p.charAt(j);
                if (c < '0' || c > '9') return null;
                v = v * 10 + (c - '0');
            }
            if (v > 255) return null;
            out[i] = (byte) v;
        }
        return out;
    }

    private static boolean isPlausibleIpv6Literal(String host) {
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            boolean ok = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F')
                    || c == ':' || c == '.';
            if (!ok) return false;
        }
        return true;
    }

    private static String canonicalIpv6(byte[] b) {
        int[] groups = new int[8];
        for (int i = 0; i < 8; i++) {
            groups[i] = ((b[i * 2] & 0xFF) << 8) | (b[i * 2 + 1] & 0xFF);
        }
        int bestStart = -1, bestLen = 0;
        int curStart = -1, curLen = 0;
        for (int i = 0; i < 8; i++) {
            if (groups[i] == 0) {
                if (curStart < 0) curStart = i;
                curLen++;
                if (curLen > bestLen) {
                    bestStart = curStart;
                    bestLen = curLen;
                }
            } else {
                curStart = -1;
                curLen = 0;
            }
        }
        if (bestLen < 2) {
            bestStart = -1;
            bestLen = 0;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            if (i == bestStart) {
                sb.append("::");
                i += bestLen - 1;
                continue;
            }
            if (i > 0 && !(bestStart >= 0 && i == bestStart + bestLen)) {
                sb.append(':');
            }
            sb.append(Integer.toHexString(groups[i]));
        }
        return sb.toString();
    }

    // ---- Typed extraction helpers ----

    static String asString(Map<String, Object> map, String key) {
        Object v = map == null ? null : map.get(key);
        return v instanceof String ? (String) v : null;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> asObject(Map<String, Object> map, String key) {
        Object v = map == null ? null : map.get(key);
        return v instanceof Map ? (Map<String, Object>) v : null;
    }

    static Long asExactLong(Map<String, Object> map, String key) {
        Object v = map == null ? null : map.get(key);
        return v instanceof Long ? (Long) v : (v instanceof Integer ? ((Integer) v).longValue() : null);
    }

    static Integer asExactInt(Map<String, Object> map, String key) {
        Long v = asExactLong(map, key);
        if (v == null || v < Integer.MIN_VALUE || v > Integer.MAX_VALUE) return null;
        return v.intValue();
    }

    static Boolean asBool(Map<String, Object> map, String key) {
        Object v = map == null ? null : map.get(key);
        return v instanceof Boolean ? (Boolean) v : null;
    }

    static Double asNumber(Map<String, Object> map, String key) {
        Object v = map == null ? null : map.get(key);
        if (v instanceof Number) return ((Number) v).doubleValue();
        return null;
    }
}
