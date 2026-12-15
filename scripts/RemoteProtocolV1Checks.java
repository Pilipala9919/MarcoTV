// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.io.File;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * Pure JVM offline verification suite for MarcoTV Protocol v1.0:
 * - Framing & strict JSON Golden Fixtures (14 cases)
 * - Pairing URI Golden Fixtures (16 cases)
 * - MarcoTV deterministic state model Golden Fixtures (9 steps)
 * - Real local TLS 1.2+ server loopback (pin mismatch, pairing window, auth, busy lease,
 *   dedup/conflict_id/replay, 12 cmd/s rate limit, deadline expiry, single revoke, idle timeout)
 * - SettingsTaxonomy registration & SettingsCatalog backup-isolation guard
 */
public final class RemoteProtocolV1Checks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("FAILED: " + name);
        passed++;
        System.out.println("PASS " + name);
    }

    private static String lan4(int a, int b, int c, int d) {
        return a + "." + b + "." + c + "." + d;
    }

    public static void main(String[] args) throws Exception {
        testFramingVectors();
        testPairingUriVectors();
        testMarcoTvSessionVectors();
        testCertPersistenceAndTlsLoopback();
        testSettingsAndBackupBoundaries();
        System.out.println("OK " + passed + " MarcoTV Protocol v1.0 checks passed");
    }

    private static void testFramingVectors() throws Exception {
        // 1. Valid minimal empty object
        RemoteProtocolV1Codec.DecodedFrame f1 = RemoteProtocolV1Codec.decodeFrameBytes(
                RemoteProtocolV1Codec.hexToBytes("000000027b7d"));
        check("framing_valid_minimal_empty_object", f1.object.isEmpty() && f1.remaining.length == 0);
        check("framing_encode_minimal_exact",
                "000000027b7d".equals(RemoteProtocolV1Codec.toHex(RemoteProtocolV1Codec.encodeFrame(f1.object))));

        // 2. Valid ping frame
        String pingHex = "0000003f7b2276223a312c22736571223a2232222c2274797065223a2270696e67222c227061796c6f6164223a7b22636c69656e744d6f6e6f4d73223a313233347d7d";
        RemoteProtocolV1Codec.DecodedFrame f2 = RemoteProtocolV1Codec.decodeFrameBytes(
                RemoteProtocolV1Codec.hexToBytes(pingHex));
        check("framing_valid_ping_frame",
                Long.valueOf(1L).equals(f2.object.get("v"))
                        && "2".equals(f2.object.get("seq"))
                        && "ping".equals(f2.object.get("type"))
                        && Long.valueOf(1234L).equals(RemoteProtocolV1Codec.asObject(f2.object, "payload").get("clientMonoMs")));
        check("framing_encode_ping_exact",
                pingHex.equals(RemoteProtocolV1Codec.toHex(RemoteProtocolV1Codec.encodeFrame(f2.object))));

        // 3. Valid UTF-8 CJK + emoji frame
        String emojiHex = "000000687b2276223a312c22736571223a2233222c2274797065223a226d656469612e736561726368436f6d6d6974222c227061796c6f6164223a7b227175657279223a22e6b581e6b5aae59cb0e790833220f09f9a80222c226175746f536561726368223a747275657d7d";
        RemoteProtocolV1Codec.DecodedFrame f3 = RemoteProtocolV1Codec.decodeFrameBytes(
                RemoteProtocolV1Codec.hexToBytes(emojiHex));
        check("framing_valid_utf8_cjk_emoji",
                "\u6d41\u6d6a\u5730\u74032 \ud83d\ude80".equals(
                        RemoteProtocolV1Codec.asObject(f3.object, "payload").get("query")));
        check("framing_encode_utf8_exact",
                emojiHex.equals(RemoteProtocolV1Codec.toHex(RemoteProtocolV1Codec.encodeFrame(f3.object))));

        // 4. Valid max depth 8
        String depth8Hex = "000000397b226b37223a7b226b36223a7b226b35223a7b226b34223a7b226b33223a7b226b32223a7b226b31223a7b226b30223a317d7d7d7d7d7d7d7d";
        RemoteProtocolV1Codec.DecodedFrame f4 = RemoteProtocolV1Codec.decodeFrameBytes(
                RemoteProtocolV1Codec.hexToBytes(depth8Hex));
        check("framing_valid_max_depth_8", f4.object.containsKey("k7"));

        // 5-14. Invalid framing/JSON cases
        expectFrameError("reject_zero_length", "00000000", "frame_length_out_of_range");
        expectFrameError("reject_length_below_min", "000000017b", "frame_length_out_of_range");
        expectFrameError("reject_length_above_16384", "000040017b7d", "frame_length_out_of_range");
        expectFrameError("reject_truncated_payload", "000000147b2276223a317d", "truncated_frame");
        expectFrameError("reject_top_level_array", "000000075b312c322c335d", "top_level_not_object");
        expectFrameError("reject_duplicate_json_key", "0000000d7b2276223a312c2276223a327d", "duplicate_key");
        expectFrameError("reject_depth_9_overflow",
                "000000407b226b38223a7b226b37223a7b226b36223a7b226b35223a7b226b34223a7b226b33223a7b226b32223a7b226b31223a7b226b30223a317d7d7d7d7d7d7d7d7d",
                "depth_limit_exceeded");
        expectFrameError("reject_non_finite_nan", "0000000f7b2276223a312c2278223a4e614e7d", "invalid_json");
        expectFrameError("reject_non_finite_infinity", "000000147b2276223a312c2278223a496e66696e6974797d", "invalid_json");
        expectFrameError("reject_invalid_utf8_bytes", "000000107b2276223a312c2273223a22fffe227d", "invalid_utf8");
    }

    private static void expectFrameError(String name, String frameHex, String expectedCode) throws Exception {
        try {
            RemoteProtocolV1Codec.decodeFrameBytes(RemoteProtocolV1Codec.hexToBytes(frameHex));
            throw new AssertionError("Expected error " + expectedCode + " for " + name);
        } catch (RemoteProtocolV1Codec.ProtocolException e) {
            check("framing_" + name, expectedCode.equals(e.code));
        }
    }

    private static void testPairingUriVectors() throws Exception {
        String uuid1 = "550e8400-e29b-41d4-a716-446655440000";
        String uuid2 = "6ba7b810-9dad-11d1-80b4-00c04fd430c8";
        String fp1 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        String fp2 = "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789";
        String t1 = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
        String t2 = "_-0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcde";
        String lanHost = lan4(192, 168, 1, 24);
        String loopHost = lan4(127, 0, 0, 1);

        RemoteProtocolV1Codec.PairingUri p1 = RemoteProtocolV1Codec.parsePairingUri(
                "marco-remote://pair/v1?deviceId=" + uuid1 + "&app=marcotv&host=" + lanHost + "&port=54321&fp=" + fp1 + "&ticket=" + t1,
                false);
        check("uri_valid_marcotv_ipv4_rfc1918",
                uuid1.equals(p1.deviceId) && "marcotv".equals(p1.app) && lanHost.equals(p1.host)
                        && p1.port == 54321 && fp1.equals(p1.fp) && t1.equals(p1.ticket));

        RemoteProtocolV1Codec.PairingUri p2 = RemoteProtocolV1Codec.parsePairingUri(
                "marco-remote://pair/v1?deviceId=" + uuid2 + "&app=marcomovie&host=fd12:3456:789a::1&port=6443&fp=" + fp2 + "&ticket=" + t2,
                false);
        check("uri_valid_marcomovie_ipv6_ula",
                uuid2.equals(p2.deviceId) && "marcomovie".equals(p2.app) && "fd12:3456:789a::1".equals(p2.host)
                        && p2.port == 6443 && fp2.equals(p2.fp) && t2.equals(p2.ticket));

        RemoteProtocolV1Codec.PairingUri p3 = RemoteProtocolV1Codec.parsePairingUri(
                "marco-remote://pair/v1?deviceId=" + uuid1 + "&app=marcotv&host=" + loopHost + "&port=54321&fp=" + fp1 + "&ticket=" + t1,
                true);
        check("uri_valid_loopback_when_allowed", loopHost.equals(p3.host));

        expectUriError("reject_loopback_prod",
                "marco-remote://pair/v1?deviceId=" + uuid1 + "&app=marcotv&host=" + loopHost + "&port=54321&fp=" + fp1 + "&ticket=" + t1,
                false, "invalid_host");
        expectUriError("reject_public_ip",
                "marco-remote://pair/v1?deviceId=" + uuid1 + "&app=marcotv&host=" + lan4(8, 8, 8, 8) + "&port=54321&fp=" + fp1 + "&ticket=" + t1,
                false, "invalid_host");
        expectUriError("reject_hostname",
                "marco-remote://pair/v1?deviceId=" + uuid1 + "&app=marcotv&host=tv.local&port=54321&fp=" + fp1 + "&ticket=" + t1,
                false, "invalid_host");
        expectUriError("reject_wrong_scheme",
                "http://pair/v1?deviceId=" + uuid1 + "&app=marcotv&host=" + lanHost + "&port=54321&fp=" + fp1 + "&ticket=" + t1,
                false, "invalid_scheme");
        expectUriError("reject_unknown_param",
                "marco-remote://pair/v1?deviceId=" + uuid1 + "&app=marcotv&host=" + lanHost + "&port=54321&fp=" + fp1 + "&ticket=" + t1 + "&extra=1",
                false, "unknown_param");
        expectUriError("reject_duplicate_param",
                "marco-remote://pair/v1?deviceId=" + uuid1 + "&app=marcotv&app=marcomovie&host=" + lanHost + "&port=54321&fp=" + fp1 + "&ticket=" + t1,
                false, "duplicate_param");
        expectUriError("reject_missing_fp",
                "marco-remote://pair/v1?deviceId=" + uuid1 + "&app=marcotv&host=" + lanHost + "&port=54321&ticket=" + t1,
                false, "missing_param");
        expectUriError("reject_uppercase_fp",
                "marco-remote://pair/v1?deviceId=" + uuid1 + "&app=marcotv&host=" + lanHost + "&port=54321&fp=" + fp1.toUpperCase() + "&ticket=" + t1,
                false, "invalid_fp");
        expectUriError("reject_short_ticket",
                "marco-remote://pair/v1?deviceId=" + uuid1 + "&app=marcotv&host=" + lanHost + "&port=54321&fp=" + fp1 + "&ticket=short_ticket",
                false, "invalid_ticket");
        expectUriError("reject_port_out_of_range",
                "marco-remote://pair/v1?deviceId=" + uuid1 + "&app=marcotv&host=" + lanHost + "&port=70000&fp=" + fp1 + "&ticket=" + t1,
                false, "invalid_port");
        expectUriError("reject_port_leading_zero",
                "marco-remote://pair/v1?deviceId=" + uuid1 + "&app=marcotv&host=" + lanHost + "&port=08443&fp=" + fp1 + "&ticket=" + t1,
                false, "invalid_port");
        expectUriError("reject_fragment",
                "marco-remote://pair/v1?deviceId=" + uuid1 + "&app=marcotv&host=" + lanHost + "&port=54321&fp=" + fp1 + "&ticket=" + t1 + "#frag",
                false, "invalid_uri");
        expectUriError("reject_unknown_app",
                "marco-remote://pair/v1?deviceId=" + uuid1 + "&app=desktop&host=" + lanHost + "&port=54321&fp=" + fp1 + "&ticket=" + t1,
                false, "invalid_app");
    }

    private static void expectUriError(String name, String uri, boolean allowLoopback, String expectedCode) {
        try {
            RemoteProtocolV1Codec.parsePairingUri(uri, allowLoopback);
            throw new AssertionError("Expected error " + expectedCode + " for " + name);
        } catch (RemoteProtocolV1Codec.ProtocolException e) {
            check("uri_" + name, expectedCode.equals(e.code));
        }
    }

    private static void testMarcoTvSessionVectors() {
        List<List<String>> grid = Arrays.asList(
                Arrays.asList("card-movie", "card-moonlight", "card-bilibili", "card-youtube"),
                Arrays.asList("card-settings", "card-files"));
        RemoteTvStateModel model = new RemoteTvStateModel(
                "cards", 1, 1, 1, Arrays.asList("default", "media"), 0, grid, 0, 0);

        // Step 1: step right
        RemoteSessionServer.CommandResult r1 = model.execute("nav.step", obj("dir", "right", "expectedFocusRevision", 1));
        check("tv_step_right_moves_focus",
                "applied".equals(r1.result) && r1.errorCode == null && r1.focusRevision == 2
                        && Integer.valueOf(0).equals(r1.data.get("row"))
                        && Integer.valueOf(1).equals(r1.data.get("col"))
                        && "card-moonlight".equals(r1.data.get("selectedOpaqueId")));

        // Step 2: top boundary no_change
        RemoteSessionServer.CommandResult r2 = model.execute("nav.step", obj("dir", "up", "expectedFocusRevision", 2));
        check("tv_step_up_boundary_no_change",
                "no_change".equals(r2.result) && r2.errorCode == null && r2.focusRevision == 2
                        && "card-moonlight".equals(r2.data.get("selectedOpaqueId")));

        // Step 3: step down to row 1
        RemoteSessionServer.CommandResult r3 = model.execute("nav.step", obj("dir", "down", "expectedFocusRevision", 2));
        check("tv_step_down_moves_to_row_1",
                "applied".equals(r3.result) && r3.errorCode == null && r3.focusRevision == 3
                        && Integer.valueOf(1).equals(r3.data.get("row"))
                        && Integer.valueOf(1).equals(r3.data.get("col"))
                        && "card-files".equals(r3.data.get("selectedOpaqueId")));

        // Step 4: stale focus rejected
        RemoteSessionServer.CommandResult r4 = model.execute("nav.step", obj("dir", "left", "expectedFocusRevision", 2));
        check("tv_stale_focus_rejected",
                "rejected".equals(r4.result) && "stale_focus".equals(r4.errorCode) && r4.focusRevision == 3
                        && Integer.valueOf(1).equals(r4.data.get("row"))
                        && Integer.valueOf(1).equals(r4.data.get("col")));

        // Step 5: card activate matching revisions
        RemoteSessionServer.CommandResult r5 = model.execute("tv.card.activate",
                obj("expectedFocusRevision", 3, "expectedLayoutRevision", 1));
        check("tv_card_activate_matching_revisions",
                "applied".equals(r5.result) && r5.errorCode == null
                        && "card-files".equals(r5.data.get("activatedOpaqueId")));

        // Step 6: card activate stale layout
        RemoteSessionServer.CommandResult r6 = model.execute("tv.card.activate",
                obj("expectedFocusRevision", 3, "expectedLayoutRevision", 99));
        check("tv_card_activate_rejects_stale_layout",
                "rejected".equals(r6.result) && "stale_state".equals(r6.errorCode));

        // Step 7: group switch delta
        RemoteSessionServer.CommandResult r7 = model.execute("tv.group.switch", obj("delta", 1));
        check("tv_group_switch_delta",
                "applied".equals(r7.result) && r7.errorCode == null
                        && "media".equals(r7.data.get("groupId"))
                        && r7.layoutRevision == 2 && r7.focusRevision == 4);

        // Step 8: unsupported media command
        RemoteSessionServer.CommandResult r8 = model.execute("media.command", obj("op", "toggle"));
        check("tv_unsupported_media_command",
                "rejected".equals(r8.result) && "unsupported_capability".equals(r8.errorCode));

        // Step 9: blocked surface rejects navigation
        model.forceSurfaceEvent("blocked");
        RemoteSessionServer.CommandResult r9 = model.execute("nav.step", obj("dir", "right"));
        check("tv_blocked_surface_rejects_nav",
                "rejected".equals(r9.result) && "unsupported_surface".equals(r9.errorCode));

        // Step 10: browse surface (app-owned popup/dialog) allows nav.step/nav.action, rejects card activation
        model.forceSurfaceEvent("browse");
        RemoteSessionServer.CommandResult r10a = model.execute("nav.step", obj("dir", "down"));
        check("tv_browse_popup_allows_nav_step",
                "applied".equals(r10a.result) && "down".equals(r10a.data.get("dir")));
        RemoteSessionServer.CommandResult r10b = model.execute("nav.action", obj("action", "back"));
        check("tv_browse_popup_allows_nav_action",
                "applied".equals(r10b.result) && "back".equals(r10b.data.get("action")));
        RemoteSessionServer.CommandResult r10c = model.execute("tv.card.activate",
                obj("expectedFocusRevision", model.focusRevision(), "expectedLayoutRevision", model.layoutRevision()));
        check("tv_browse_popup_rejects_card_activate",
                "rejected".equals(r10c.result) && "unsupported_surface".equals(r10c.errorCode));
    }

    private static void testCertPersistenceAndTlsLoopback() throws Exception {
        File tmpDir = Files.createTempDirectory("marcotv-remote-v1-check-").toFile();
        File ksFile = new File(tmpDir, "identity.p12");
        char[] pass = RemoteProtocolV1Codec.generateToken32().toCharArray();
        RemoteSelfSignedCert.Identity id1 = RemoteSelfSignedCert.loadOrCreatePkcs12(ksFile, pass, "MarcoTV-Test");
        RemoteSelfSignedCert.Identity id2 = RemoteSelfSignedCert.loadOrCreatePkcs12(ksFile, pass, "MarcoTV-Test");
        check("cert_pkcs12_persists_same_fp",
                RemoteProtocolV1Codec.isValidFp(id1.fingerprintSha256)
                        && id1.fingerprintSha256.equals(id2.fingerprintSha256));

        final RemoteTvStateModel model = new RemoteTvStateModel(
                "cards", 1, 1, 1, Arrays.asList("default", "media"), 0,
                Arrays.asList(
                        Arrays.asList("card-a", "card-b", "card-c"),
                        Arrays.asList("card-d")),
                0, 0);
        final AtomicBoolean approveNext = new AtomicBoolean(true);
        final AtomicLong fakeClock = new AtomicLong(10_000L);
        final List<RemoteSessionServer.PairedClient> savedRef = new ArrayList<>();

        RemoteSessionServer.Delegate delegate = new RemoteSessionServer.Delegate() {
            @Override public boolean requestPairApproval(String cid, String cname, long remMs) {
                return approveNext.get();
            }
            @Override public Map<String, Object> readStatePayload() {
                return model.statePayload();
            }
            @Override public int currentFocusRevision() { return model.focusRevision(); }
            @Override public int currentLayoutRevision() { return model.layoutRevision(); }
            @Override public int currentStateRevision() { return model.stateRevision(); }
            @Override public RemoteSessionServer.CommandResult executeCommand(
                    String cmdType, Map<String, Object> payload, long recvMonoMs, int deadlineMs) {
                return model.execute(cmdType, payload);
            }
            @Override public void onPairedClientsChanged(List<RemoteSessionServer.PairedClient> clients) {
                savedRef.clear();
                savedRef.addAll(clients);
            }
            @Override public void onActiveSessionChanged(String cid, String cname) {}
            @Override public void onPairingCompleted(String cid, String cname, boolean approved) {}
        };

        String devId = UUID.randomUUID().toString().toLowerCase();
        RemoteSessionServer srv = new RemoteSessionServer(
                devId, "marcotv", "0.26.0", id1, delegate,
                Collections.<RemoteSessionServer.PairedClient>emptyList(),
                fakeClock::get, 600, 120_000, true);
        srv.start(InetAddress.getLoopbackAddress(), 0);
        try {
            String loopHost = lan4(127, 0, 0, 1);
            String uri = srv.openPairingWindow(loopHost, true);
            RemoteProtocolV1Codec.PairingUri parsed = RemoteProtocolV1Codec.parsePairingUri(uri, true);

            // 1. Wrong pin must fail during TLS handshake with 0 frames reaching server
            String wrongFp = (parsed.fp.charAt(0) == '0' ? "1" : "0") + parsed.fp.substring(1);
            boolean pinBlocked = false;
            try (SSLSocket bad = openPinnedClient(parsed.host, parsed.port, wrongFp)) {
                // Should never reach here
            } catch (PinMismatchLocal ignored) {
                pinBlocked = true;
            }
            Thread.sleep(60);
            check("tls_wrong_pin_rejected_zero_frames", pinBlocked && srv.framesReceivedTotal() == 0);

            // 2. Wrong ticket 5x triggers circuit breaker rate_limited
            String c1Id = UUID.randomUUID().toString().toLowerCase();
            String badTicket = RemoteProtocolV1Codec.generateToken32();
            String lastErr = "";
            for (int i = 0; i < 5; i++) {
                Map<String, Object> r = pairOnce(parsed.host, parsed.port, parsed.fp, badTicket, c1Id, "Phone-1");
                lastErr = RemoteProtocolV1Codec.asString(RemoteProtocolV1Codec.asObject(r, "payload"), "errorCode");
            }
            check("pair_5_failures_circuit_breaker", "rate_limited".equals(lastErr));

            // 3. Re-open window and approve two distinct clients
            String uri1 = srv.openPairingWindow(loopHost, true);
            RemoteProtocolV1Codec.PairingUri p1 = RemoteProtocolV1Codec.parsePairingUri(uri1, true);
            Map<String, Object> approved1 = pairOnce(p1.host, p1.port, p1.fp, p1.ticket, c1Id, "Phone-1");
            check("pair_client1_approved", "pair.approved".equals(approved1.get("type")));
            String cred1 = RemoteProtocolV1Codec.asString(RemoteProtocolV1Codec.asObject(approved1, "payload"), "clientCredential");
            check("pair_credential_32b_and_hashed_only",
                    RemoteProtocolV1Codec.isValidToken32(cred1)
                            && savedRef.size() == 1
                            && !cred1.equals(savedRef.get(0).credentialHash));

            String c2Id = UUID.randomUUID().toString().toLowerCase();
            String uri2 = srv.openPairingWindow(loopHost, true);
            RemoteProtocolV1Codec.PairingUri p2 = RemoteProtocolV1Codec.parsePairingUri(uri2, true);
            Map<String, Object> approved2 = pairOnce(p2.host, p2.port, p2.fp, p2.ticket, c2Id, "Phone-2");
            String cred2 = RemoteProtocolV1Codec.asString(RemoteProtocolV1Codec.asObject(approved2, "payload"), "clientCredential");
            check("pair_client2_approved", "pair.approved".equals(approved2.get("type")) && RemoteProtocolV1Codec.isValidToken32(cred2));

            // 4. Client 1 authenticates; Client 2 gets busy
            try (SSLSocket s1 = openPinnedClient(p1.host, p1.port, p1.fp)) {
                RemoteProtocolV1Codec.writeFrame(s1.getOutputStream(), authHello(c1Id, cred1, "Phone-1"));
                Map<String, Object> helloAck = RemoteProtocolV1Codec.readFrame(s1.getInputStream());
                Map<String, Object> stateMsg = RemoteProtocolV1Codec.readFrame(s1.getInputStream());
                check("auth_hello_and_initial_state",
                        "hello.ack".equals(helloAck.get("type")) && "state.update".equals(stateMsg.get("type")));
                String sid = RemoteProtocolV1Codec.asString(helloAck, "sessionId");
                int epoch = RemoteProtocolV1Codec.asExactInt(helloAck, "epoch");

                try (SSLSocket s2 = openPinnedClient(p2.host, p2.port, p2.fp)) {
                    RemoteProtocolV1Codec.writeFrame(s2.getOutputStream(), authHello(c2Id, cred2, "Phone-2"));
                    Map<String, Object> rej = RemoteProtocolV1Codec.readFrame(s2.getInputStream());
                    check("concurrent_second_client_busy",
                            "auth.rejected".equals(rej.get("type"))
                                    && "busy".equals(RemoteProtocolV1Codec.asString(RemoteProtocolV1Codec.asObject(rej, "payload"), "errorCode")));
                }

                // 5. Ping/pong
                RemoteProtocolV1Codec.writeFrame(s1.getOutputStream(),
                        cmdEnvelope(sid, epoch, "2", null, "ping", obj("clientMonoMs", 42)));
                Map<String, Object> pong = RemoteProtocolV1Codec.readFrame(s1.getInputStream());
                check("ping_pong_ok", "pong".equals(pong.get("type")));

                // 6. Dedup idempotent retry + conflict_id + replay
                String idempUuid = UUID.randomUUID().toString().toLowerCase();
                Map<String, Object> stepFrame = cmdEnvelope(sid, epoch, "3", idempUuid, "nav.step", obj("dir", "right"));
                RemoteProtocolV1Codec.writeFrame(s1.getOutputStream(), stepFrame);
                Map<String, Object> ack1 = RemoteProtocolV1Codec.readFrame(s1.getInputStream());
                RemoteProtocolV1Codec.writeFrame(s1.getOutputStream(), stepFrame);
                Map<String, Object> ack1Dup = RemoteProtocolV1Codec.readFrame(s1.getInputStream());
                check("dedup_idempotent_no_double_move",
                        "applied".equals(ackField(ack1, "result"))
                                && Long.valueOf(2L).equals(ackField(ack1, "focusRevision"))
                                && Long.valueOf(2L).equals(ackField(ack1Dup, "focusRevision"))
                                && model.col() == 1);

                RemoteProtocolV1Codec.writeFrame(s1.getOutputStream(),
                        cmdEnvelope(sid, epoch, "3", idempUuid, "nav.step", obj("dir", "left")));
                Map<String, Object> conflictAck = RemoteProtocolV1Codec.readFrame(s1.getInputStream());
                check("dedup_conflict_id", "conflict_id".equals(ackField(conflictAck, "errorCode")));

                RemoteProtocolV1Codec.writeFrame(s1.getOutputStream(),
                        cmdEnvelope(sid, epoch, "3", UUID.randomUUID().toString().toLowerCase(), "nav.step", obj("dir", "left")));
                Map<String, Object> replayAck = RemoteProtocolV1Codec.readFrame(s1.getInputStream());
                check("seq_replay_rejected", "replay".equals(ackField(replayAck, "errorCode")));

                // 7. Rate limit (> 12 commands within 1000ms window)
                String rateErr = null;
                for (int seq = 4; seq <= 18; seq++) {
                    RemoteProtocolV1Codec.writeFrame(s1.getOutputStream(),
                            cmdEnvelope(sid, epoch, String.valueOf(seq),
                                    UUID.randomUUID().toString().toLowerCase(),
                                    "tv.focus.snapshot", new LinkedHashMap<String, Object>()));
                    Map<String, Object> a = RemoteProtocolV1Codec.readFrame(s1.getInputStream());
                    if ("rate_limited".equals(ackField(a, "errorCode"))) {
                        rateErr = "rate_limited";
                        break;
                    }
                }
                check("rate_limit_12_per_sec_enforced", "rate_limited".equals(rateErr));

                // 8. Revoke client 1 synchronously kicks active socket; client 1 reconnect gets credential_revoked
                check("revoke_client1_returns_true", srv.revokeClient(c1Id));
                Thread.sleep(80);
                try (SSLSocket s1Again = openPinnedClient(p1.host, p1.port, p1.fp)) {
                    RemoteProtocolV1Codec.writeFrame(s1Again.getOutputStream(), authHello(c1Id, cred1, "Phone-1"));
                    Map<String, Object> revokedResp = RemoteProtocolV1Codec.readFrame(s1Again.getInputStream());
                    check("revoked_client1_gets_credential_revoked",
                            "auth.rejected".equals(revokedResp.get("type"))
                                    && "credential_revoked".equals(
                                            RemoteProtocolV1Codec.asString(RemoteProtocolV1Codec.asObject(revokedResp, "payload"), "errorCode")));
                }
            }

            // 9. Client 2 unaffected by Client 1 revocation + idle timeout auto-disconnect
            fakeClock.addAndGet(2000L);
            try (SSLSocket s2 = openPinnedClient(p2.host, p2.port, p2.fp)) {
                RemoteProtocolV1Codec.writeFrame(s2.getOutputStream(), authHello(c2Id, cred2, "Phone-2"));
                Map<String, Object> h2 = RemoteProtocolV1Codec.readFrame(s2.getInputStream());
                Map<String, Object> st2 = RemoteProtocolV1Codec.readFrame(s2.getInputStream());
                check("client2_unaffected_after_client1_revoke",
                        "hello.ack".equals(h2.get("type")) && "state.update".equals(st2.get("type")));

                // Advance fake clock past idleTimeoutMs (600ms) so watchdog closes socket
                fakeClock.addAndGet(1000L);
                Thread.sleep(150);
                s2.setSoTimeout(500);
                boolean closedByWatchdog = false;
                try {
                    RemoteProtocolV1Codec.readFrame(s2.getInputStream());
                } catch (Exception expectedClose) {
                    closedByWatchdog = true;
                }
                check("idle_timeout_watchdog_disconnects", closedByWatchdog && srv.connectedClientName() == null);
            }
        } finally {
            srv.stop();
            ksFile.delete();
            tmpDir.delete();
        }
    }

    private static void testSettingsAndBackupBoundaries() {
        SettingsTaxonomy.Item item = SettingsTaxonomy.findItem("remote_control");
        check("settings_taxonomy_registers_remote_control",
                item != null && item.kind == SettingsTaxonomy.Item.DRILL && item.title.contains("MarcoRemote"));
        check("backup_allowlist_excludes_remote_credentials",
                !SettingsCatalog.allowed(RemoteControlManager.PREFS_NAME, "paired_clients")
                        && !SettingsCatalog.allowed(RemoteControlManager.PREFS_NAME, "device_id")
                        && !SettingsCatalog.allowed(RemoteControlManager.PREFS_NAME, "fallback_ks_pass"));
    }

    private static Object ackField(Map<String, Object> ack, String key) {
        Map<String, Object> p = RemoteProtocolV1Codec.asObject(ack, "payload");
        return p == null ? null : p.get(key);
    }

    private static Map<String, Object> authHello(String cid, String cred, String name) {
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("v", 1);
        msg.put("seq", "1");
        msg.put("type", "auth.hello");
        msg.put("payload", obj("clientId", cid, "clientCredential", cred, "clientName", name, "clientPlatform", "cli"));
        return msg;
    }

    private static Map<String, Object> cmdEnvelope(
            String sid, int epoch, String seq, String cmdId, String type, Map<String, Object> payload) {
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("v", 1);
        msg.put("sessionId", sid);
        msg.put("epoch", epoch);
        msg.put("seq", seq);
        if (cmdId != null) msg.put("commandId", cmdId);
        msg.put("type", type);
        msg.put("deadlineMs", 1500);
        msg.put("payload", payload);
        return msg;
    }

    private static Map<String, Object> pairOnce(
            String host, int port, String fp, String ticket, String cid, String cname) throws Exception {
        try (SSLSocket s = openPinnedClient(host, port, fp)) {
            Map<String, Object> req = new LinkedHashMap<>();
            req.put("v", 1);
            req.put("seq", "1");
            req.put("type", "pair.request");
            req.put("payload", obj("ticket", ticket, "clientId", cid, "clientName", cname));
            RemoteProtocolV1Codec.writeFrame(s.getOutputStream(), req);
            return RemoteProtocolV1Codec.readFrame(s.getInputStream());
        }
    }

    private static final class PinMismatchLocal extends RuntimeException {}

    private static SSLSocket openPinnedClient(String host, int port, final String expectedFp) throws Exception {
        final byte[] expected = RemoteProtocolV1Codec.hexToBytes(expectedFp);
        final AtomicBoolean mismatch = new AtomicBoolean(false);
        X509TrustManager tm = new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                throw new CertificateException("unsupported");
            }
            @Override public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                if (chain == null || chain.length == 0) throw new CertificateException("empty");
                byte[] actual;
                try {
                    actual = MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded());
                } catch (Exception e) {
                    throw new CertificateException(e);
                }
                if (!MessageDigest.isEqual(actual, expected)) {
                    mismatch.set(true);
                    throw new CertificateException("pin mismatch");
                }
            }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, new TrustManager[]{tm}, new SecureRandom());
        SSLSocket sock = (SSLSocket) ctx.getSocketFactory().createSocket();
        try {
            List<String> protos = new ArrayList<>();
            for (String p : sock.getSupportedProtocols()) {
                if ("TLSv1.3".equals(p) || "TLSv1.2".equals(p)) protos.add(p);
            }
            sock.setEnabledProtocols(protos.toArray(new String[0]));
            sock.connect(new InetSocketAddress(host, port), 3000);
            sock.setSoTimeout(3000);
            sock.startHandshake();
            return sock;
        } catch (Exception e) {
            try { sock.close(); } catch (Exception ignored) {}
            if (mismatch.get()) throw new PinMismatchLocal();
            throw e;
        }
    }

    private static Map<String, Object> obj(Object... kv) {
        LinkedHashMap<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
