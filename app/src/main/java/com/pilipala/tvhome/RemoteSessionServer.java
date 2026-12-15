// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.io.EOFException;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSocket;

/**
 * Pure JVM TLS 1.2+ server implementing frozen PROTOCOL_MARCO_APP_V1:
 * - Strict separation between pairing connection and authenticated control connection
 * - 120s pairing window with 5-failure circuit breaker and single pending approval
 * - Up to 8 paired clients with SHA-256 credential hashes (plaintext never persisted)
 * - Single active control lease (busy rejection for concurrent controllers)
 * - Synchronous in-memory revocation + asynchronous socket teardown (UI-thread safe)
 * - Bounded 64-entry FIFO commandId dedup + strict monotonic uint64 seq high-water mark
 * - Sliding 1000ms 12 cmd/s rate limiter + configurable idle timeout watchdog
 */
final class RemoteSessionServer {
    interface Clock {
        long monoMs();
    }

    static final class PairedClient {
        final String clientId;
        final String clientName;
        final String credentialHash;
        final long pairedAtEpochSec;
        volatile boolean revoked;

        PairedClient(String clientId, String clientName, String credentialHash, long pairedAtEpochSec, boolean revoked) {
            this.clientId = clientId;
            this.clientName = clientName;
            this.credentialHash = credentialHash;
            this.pairedAtEpochSec = pairedAtEpochSec;
            this.revoked = revoked;
        }
    }

    static final class CommandResult {
        final String result;
        final String errorCode;
        final int focusRevision;
        final int layoutRevision;
        final int stateRevision;
        final Map<String, Object> data;

        CommandResult(
                String result,
                String errorCode,
                int focusRevision,
                int layoutRevision,
                int stateRevision,
                Map<String, Object> data) {
            this.result = result;
            this.errorCode = errorCode;
            this.focusRevision = focusRevision;
            this.layoutRevision = layoutRevision;
            this.stateRevision = stateRevision;
            this.data = data == null ? new LinkedHashMap<String, Object>() : data;
        }
    }

    interface Delegate {
        boolean requestPairApproval(String clientId, String clientName, long remainingWindowMs);
        Map<String, Object> readStatePayload();
        int currentFocusRevision();
        int currentLayoutRevision();
        int currentStateRevision();
        CommandResult executeCommand(String cmdType, Map<String, Object> payload, long recvMonoMs, int deadlineMs);
        void onPairedClientsChanged(List<PairedClient> clients);
        void onActiveSessionChanged(String clientId, String clientName);
        void onPairingCompleted(String clientId, String clientName, boolean approved);
    }

    private static final class PairingWindow {
        final String ticketHash;
        final long expiresAtMs;
        int failures;
        boolean pending;
        boolean consumed;

        PairingWindow(String ticketHash, long expiresAtMs) {
            this.ticketHash = ticketHash;
            this.expiresAtMs = expiresAtMs;
        }
    }

    private static final class DedupEntry {
        final BigInteger origSeq;
        final String canonicalDigest;
        final Map<String, Object> cachedAck;

        DedupEntry(BigInteger origSeq, String canonicalDigest, Map<String, Object> cachedAck) {
            this.origSeq = origSeq;
            this.canonicalDigest = canonicalDigest;
            this.cachedAck = cachedAck;
        }
    }

    private static final class ActiveSession {
        final String sessionId;
        final int epoch;
        final String clientId;
        final String clientName;
        final SSLSocket socket;
        final Object writeLock = new Object();
        volatile long lastActiveMs;
        BigInteger highWaterSeq = BigInteger.ONE;
        final LinkedHashMap<String, DedupEntry> dedup = new LinkedHashMap<>();
        final Deque<Long> cmdTimestampsMs = new ArrayDeque<>();

        ActiveSession(String sessionId, int epoch, String clientId, String clientName, SSLSocket socket, long nowMs) {
            this.sessionId = sessionId;
            this.epoch = epoch;
            this.clientId = clientId;
            this.clientName = clientName;
            this.socket = socket;
            this.lastActiveMs = nowMs;
        }
    }

    private final String deviceId;
    private final String targetApp;
    private final String appVersion;
    private final RemoteSelfSignedCert.Identity identity;
    private final Delegate delegate;
    private final Clock clock;
    private final int idleTimeoutMs;
    private final int pairWindowMs;
    private final boolean allowLoopbackClients;
    private volatile int preExecuteDelayMs;

    private final Object lock = new Object();
    private final LinkedHashMap<String, PairedClient> pairedClients = new LinkedHashMap<>();
    private PairingWindow pairWindow;
    private ActiveSession activeSession;
    private int epochCounter;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicInteger connectionsAccepted = new AtomicInteger(0);
    private final AtomicInteger framesReceivedTotal = new AtomicInteger(0);

    private volatile SSLServerSocket serverSocket;
    private volatile int boundPort;
    private Thread acceptThread;
    private Thread watchdogThread;
    private final ExecutorService closeExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "marco-remote-close");
        t.setDaemon(true);
        return t;
    });
    private final ExecutorService pushExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "marco-remote-push");
        t.setDaemon(true);
        return t;
    });

    RemoteSessionServer(
            String deviceId,
            String targetApp,
            String appVersion,
            RemoteSelfSignedCert.Identity identity,
            Delegate delegate,
            List<PairedClient> initialClients,
            Clock clock,
            int idleTimeoutMs,
            int pairWindowMs,
            boolean allowLoopbackClients) {
        if (!RemoteProtocolV1Codec.isValidUuid(deviceId)) {
            throw new IllegalArgumentException("deviceId must be lowercase UUID");
        }
        if (!RemoteProtocolV1Codec.VALID_APPS.contains(targetApp)) {
            throw new IllegalArgumentException("unsupported targetApp: " + targetApp);
        }
        this.deviceId = deviceId;
        this.targetApp = targetApp;
        this.appVersion = appVersion == null ? "0.0.0" : appVersion;
        this.identity = identity;
        this.delegate = delegate;
        this.clock = clock != null ? clock : () -> System.nanoTime() / 1_000_000L;
        this.idleTimeoutMs = Math.max(200, idleTimeoutMs);
        this.pairWindowMs = Math.max(1000, pairWindowMs);
        this.allowLoopbackClients = allowLoopbackClients;
        if (initialClients != null) {
            for (PairedClient c : initialClients) {
                if (c != null && RemoteProtocolV1Codec.isValidUuid(c.clientId) && c.credentialHash != null) {
                    pairedClients.put(c.clientId, c);
                }
            }
        }
    }

    void setPreExecuteDelayMs(int delayMs) {
        this.preExecuteDelayMs = Math.max(0, delayMs);
    }

    int port() {
        return boundPort;
    }

    String deviceId() {
        return deviceId;
    }

    String fingerprintSha256() {
        return identity.fingerprintSha256;
    }

    boolean isRunning() {
        return running.get();
    }

    int connectionsAccepted() {
        return connectionsAccepted.get();
    }

    int framesReceivedTotal() {
        return framesReceivedTotal.get();
    }

    void start(InetAddress bindAddress, int preferredPort) throws IOException {
        if (!running.compareAndSet(false, true)) return;
        SSLServerSocketFactory factory = identity.sslContext.getServerSocketFactory();
        SSLServerSocket sock = null;
        try {
            sock = (SSLServerSocket) factory.createServerSocket();
            sock.setReuseAddress(true);
            try {
                sock.bind(new InetSocketAddress(bindAddress, preferredPort), 16);
            } catch (IOException preferredBusy) {
                if (preferredPort == 0) throw preferredBusy;
                sock.bind(new InetSocketAddress(bindAddress, 0), 16);
            }
            RemoteSelfSignedCert.configureTls12Plus(sock);
            sock.setSoTimeout(200);
            this.serverSocket = sock;
            this.boundPort = sock.getLocalPort();
        } catch (IOException | RuntimeException e) {
            running.set(false);
            closeQuietly(sock);
            throw e;
        }

        acceptThread = new Thread(this::acceptLoop, "marco-remote-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();

        watchdogThread = new Thread(this::watchdogLoop, "marco-remote-watchdog");
        watchdogThread.setDaemon(true);
        watchdogThread.start();
    }

    void stop() {
        if (!running.compareAndSet(true, false)) return;
        ActiveSession oldSession;
        synchronized (lock) {
            pairWindow = null;
            oldSession = activeSession;
            activeSession = null;
        }
        SSLServerSocket ss = serverSocket;
        serverSocket = null;
        boundPort = 0;
        closeAsync(ss);
        if (oldSession != null) {
            closeAsync(oldSession.socket);
            notifyActiveSessionChanged(null, null);
        }
        closeExecutor.shutdown();
        pushExecutor.shutdown();
    }

    String openPairingWindow(String hostIp, boolean allowLoopback) throws RemoteProtocolV1Codec.ProtocolException {
        if (!running.get() || boundPort <= 0) {
            throw new RemoteProtocolV1Codec.ProtocolException("unauthorized", "server not running");
        }
        String ticket = RemoteProtocolV1Codec.generateToken32();
        String uri = RemoteProtocolV1Codec.buildPairingUri(
                deviceId, targetApp, hostIp, boundPort, identity.fingerprintSha256, ticket, allowLoopback);
        synchronized (lock) {
            pairWindow = new PairingWindow(
                    RemoteProtocolV1Codec.sha256HexAscii(ticket),
                    clock.monoMs() + pairWindowMs);
        }
        return uri;
    }

    void closePairingWindow() {
        synchronized (lock) {
            pairWindow = null;
        }
    }

    long pairingRemainingMs() {
        synchronized (lock) {
            if (pairWindow == null || pairWindow.consumed) return 0L;
            long rem = pairWindow.expiresAtMs - clock.monoMs();
            if (rem <= 0L) {
                pairWindow = null;
                return 0L;
            }
            return rem;
        }
    }

    /**
     * Synchronously marks the client revoked in memory and detaches its active lease BEFORE
     * closing its TLS socket asynchronously on a background thread (UI-thread safe on Android 9).
     */
    boolean revokeClient(String clientId) {
        if (clientId == null) return false;
        ActiveSession toClose = null;
        List<PairedClient> snapshot;
        synchronized (lock) {
            PairedClient rec = pairedClients.get(clientId);
            if (rec == null) return false;
            rec.revoked = true;
            if (activeSession != null && clientId.equals(activeSession.clientId)) {
                toClose = activeSession;
                activeSession = null;
            }
            snapshot = copyPairedClientsLocked();
        }
        if (toClose != null) {
            closeAsync(toClose.socket);
            notifyActiveSessionChanged(null, null);
        }
        notifyPairedClientsChanged(snapshot);
        return true;
    }

    void clearAllPaired() {
        ActiveSession toClose;
        List<PairedClient> snapshot;
        synchronized (lock) {
            for (PairedClient rec : pairedClients.values()) {
                rec.revoked = true;
            }
            toClose = activeSession;
            activeSession = null;
            snapshot = copyPairedClientsLocked();
        }
        if (toClose != null) {
            closeAsync(toClose.socket);
            notifyActiveSessionChanged(null, null);
        }
        notifyPairedClientsChanged(snapshot);
    }

    void dropActiveSession() {
        ActiveSession toClose;
        synchronized (lock) {
            toClose = activeSession;
            activeSession = null;
        }
        if (toClose != null) {
            closeAsync(toClose.socket);
            notifyActiveSessionChanged(null, null);
        }
    }

    List<PairedClient> activePairedClients() {
        synchronized (lock) {
            ArrayList<PairedClient> out = new ArrayList<>();
            for (PairedClient c : pairedClients.values()) {
                if (!c.revoked) out.add(c);
            }
            return out;
        }
    }

    List<PairedClient> allPairedRecords() {
        synchronized (lock) {
            return copyPairedClientsLocked();
        }
    }

    String connectedClientName() {
        synchronized (lock) {
            return activeSession != null ? activeSession.clientName : null;
        }
    }

    void pushStateUpdate(final Map<String, Object> statePayload) {
        if (!running.get() || statePayload == null) return;
        final ActiveSession session;
        synchronized (lock) {
            session = activeSession;
        }
        if (session == null) return;
        try {
            pushExecutor.execute(() -> {
                synchronized (lock) {
                    if (activeSession != session) return;
                }
                Map<String, Object> msg = new LinkedHashMap<>();
                msg.put("v", RemoteProtocolV1Codec.PROTOCOL_VERSION);
                msg.put("sessionId", session.sessionId);
                msg.put("epoch", session.epoch);
                msg.put("type", "state.update");
                msg.put("payload", statePayload);
                try {
                    writeSessionFrame(session, msg);
                } catch (Exception ignored) {
                    // Read loop / watchdog handles broken peer.
                }
            });
        } catch (RuntimeException ignored) {
            // Executor already shut down.
        }
    }

    private List<PairedClient> copyPairedClientsLocked() {
        ArrayList<PairedClient> out = new ArrayList<>(pairedClients.size());
        for (PairedClient c : pairedClients.values()) {
            out.add(new PairedClient(c.clientId, c.clientName, c.credentialHash, c.pairedAtEpochSec, c.revoked));
        }
        return out;
    }

    private void notifyPairedClientsChanged(List<PairedClient> snapshot) {
        if (delegate != null) {
            try {
                delegate.onPairedClientsChanged(snapshot);
            } catch (RuntimeException ignored) {}
        }
    }

    private void notifyActiveSessionChanged(String clientId, String clientName) {
        if (delegate != null) {
            try {
                delegate.onActiveSessionChanged(clientId, clientName);
            } catch (RuntimeException ignored) {}
        }
    }

    private void acceptLoop() {
        while (running.get()) {
            SSLServerSocket ss = serverSocket;
            if (ss == null || ss.isClosed()) break;
            try {
                final SSLSocket conn = (SSLSocket) ss.accept();
                Thread worker = new Thread(() -> handleConnection(conn), "marco-remote-conn");
                worker.setDaemon(true);
                worker.start();
            } catch (SocketTimeoutException ignored) {
                // Periodic wakeup to check running flag.
            } catch (IOException e) {
                if (running.get()) {
                    try { Thread.sleep(100); } catch (InterruptedException ie) { break; }
                }
            }
        }
    }

    private void watchdogLoop() {
        while (running.get()) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                break;
            }
            ActiveSession expired = null;
            synchronized (lock) {
                if (activeSession != null && clock.monoMs() - activeSession.lastActiveMs >= idleTimeoutMs) {
                    expired = activeSession;
                    activeSession = null;
                }
                if (pairWindow != null && !pairWindow.pending && clock.monoMs() >= pairWindow.expiresAtMs) {
                    pairWindow = null;
                }
            }
            if (expired != null) {
                closeAsync(expired.socket);
                notifyActiveSessionChanged(null, null);
            }
        }
    }

    private void handleConnection(SSLSocket tls) {
        ActiveSession session = null;
        try {
            InetAddress remote = tls.getInetAddress();
            if (!RemoteProtocolV1Codec.isAllowedLanAddress(remote, allowLoopbackClients)) {
                return;
            }
            tls.setSoTimeout(3000);
            tls.setTcpNoDelay(true);
            tls.setKeepAlive(true);
            tls.startHandshake();
            String proto = tls.getSession().getProtocol();
            if (!"TLSv1.3".equals(proto) && !"TLSv1.2".equals(proto)) {
                return;
            }
            connectionsAccepted.incrementAndGet();
            tls.setSoTimeout((int) Math.max(2000L, Math.min(idleTimeoutMs, 6000L)));

            long firstDeadline = clock.monoMs() + Math.min(idleTimeoutMs, 6000);
            Map<String, Object> first = readFrameUntil(tls, firstDeadline);
            if (first == null) return;
            framesReceivedTotal.incrementAndGet();

            String msgType = RemoteProtocolV1Codec.asString(first, "type");
            if ("pair.request".equals(msgType)) {
                handlePairRequest(tls, first);
                return;
            }
            if (!"auth.hello".equals(msgType)) {
                sendSimpleReject(tls, "auth.rejected", "unauthorized");
                return;
            }

            session = handleAuthHello(tls, first);
            if (session == null) return;

            // Use full idleTimeoutMs instead of tight 250ms polling so Wi-Fi jitter or concurrent
            // state.update writes never trigger mid-frame SocketTimeoutException on Android Conscrypt.
            tls.setSoTimeout((int) Math.max(1000L, idleTimeoutMs));
            serveAuthenticatedLoop(session);
        } catch (EOFException | SSLException | RemoteProtocolV1Codec.ProtocolException ignored) {
            // Expected on wrong pin, client disconnect, or invalid frame.
        } catch (IOException ignored) {
            // Peer closed or network error.
        } finally {
            boolean clearedActive = false;
            if (session != null) {
                synchronized (lock) {
                    if (activeSession == session) {
                        activeSession = null;
                        clearedActive = true;
                    }
                }
            }
            closeQuietly(tls);
            if (clearedActive) {
                notifyActiveSessionChanged(null, null);
            }
        }
    }

    private Map<String, Object> readFrameUntil(SSLSocket tls, long deadlineMs)
            throws IOException, RemoteProtocolV1Codec.ProtocolException {
        if (!running.get() || clock.monoMs() >= deadlineMs) return null;
        try {
            return RemoteProtocolV1Codec.readFrame(tls.getInputStream());
        } catch (SocketTimeoutException timeout) {
            return null;
        }
    }

    private void handlePairRequest(SSLSocket tls, Map<String, Object> msg)
            throws IOException, RemoteProtocolV1Codec.ProtocolException {
        Integer ver = RemoteProtocolV1Codec.asExactInt(msg, "v");
        if (ver == null || ver != RemoteProtocolV1Codec.PROTOCOL_VERSION) {
            sendSimpleReject(tls, "pair.rejected", "invalid_payload");
            return;
        }
        Map<String, Object> payload = RemoteProtocolV1Codec.asObject(msg, "payload");
        if (payload == null) {
            sendSimpleReject(tls, "pair.rejected", "invalid_payload");
            return;
        }
        String ticket = RemoteProtocolV1Codec.asString(payload, "ticket");
        String clientId = RemoteProtocolV1Codec.asString(payload, "clientId");
        String rawName = RemoteProtocolV1Codec.asString(payload, "clientName");
        String clientName = rawName == null ? "" : rawName.trim();
        if (!RemoteProtocolV1Codec.isValidToken32(ticket)
                || !RemoteProtocolV1Codec.isValidUuid(clientId)
                || clientName.isEmpty()
                || clientName.length() > 64) {
            sendSimpleReject(tls, "pair.rejected", "invalid_payload");
            return;
        }

        PairingWindow win;
        long remainingMs;
        synchronized (lock) {
            win = pairWindow;
            long now = clock.monoMs();
            if (win == null || win.consumed) {
                sendSimpleReject(tls, "pair.rejected", "unauthorized");
                return;
            }
            if (now >= win.expiresAtMs) {
                pairWindow = null;
                sendSimpleReject(tls, "pair.rejected", "expired");
                return;
            }
            if (win.pending) {
                sendSimpleReject(tls, "pair.rejected", "busy");
                return;
            }
            int activeCount = 0;
            for (PairedClient c : pairedClients.values()) {
                if (!c.revoked) activeCount++;
            }
            PairedClient existing = pairedClients.get(clientId);
            boolean countsAsNew = existing == null || existing.revoked;
            if (countsAsNew && activeCount >= RemoteProtocolV1Codec.MAX_PAIRED_CLIENTS) {
                sendSimpleReject(tls, "pair.rejected", "busy");
                return;
            }
            String digest = RemoteProtocolV1Codec.sha256HexAscii(ticket);
            if (!RemoteProtocolV1Codec.constantTimeEquals(digest, win.ticketHash)) {
                win.failures++;
                if (win.failures >= RemoteProtocolV1Codec.MAX_PAIR_FAILURES) {
                    pairWindow = null;
                    sendSimpleReject(tls, "pair.rejected", "rate_limited");
                } else {
                    sendSimpleReject(tls, "pair.rejected", "unauthorized");
                }
                return;
            }
            win.pending = true;
            remainingMs = Math.max(1000L, win.expiresAtMs - now);
        }

        boolean approved = false;
        try {
            approved = delegate != null && delegate.requestPairApproval(clientId, clientName, remainingMs);
        } finally {
            synchronized (lock) {
                if (pairWindow == win) {
                    win.pending = false;
                }
            }
        }

        String credential;
        long pairedAtEpochSec = System.currentTimeMillis() / 1000L;
        List<PairedClient> snapshot;
        synchronized (lock) {
            long now = clock.monoMs();
            if (pairWindow != win || win.consumed || now >= win.expiresAtMs) {
                sendSimpleReject(tls, "pair.rejected", "expired");
                return;
            }
            if (!approved) {
                win.failures++;
                if (win.failures >= RemoteProtocolV1Codec.MAX_PAIR_FAILURES) {
                    pairWindow = null;
                }
                sendSimpleReject(tls, "pair.rejected", "unauthorized");
                notifyPairingCompleted(clientId, clientName, false);
                return;
            }
            win.consumed = true;
            pairWindow = null;
            credential = RemoteProtocolV1Codec.generateToken32();
            String credHash = RemoteProtocolV1Codec.sha256HexAscii(credential);
            pairedClients.put(clientId, new PairedClient(clientId, clientName, credHash, pairedAtEpochSec, false));
            snapshot = copyPairedClientsLocked();
        }

        notifyPairedClientsChanged(snapshot);

        Map<String, Object> respPayload = new LinkedHashMap<>();
        respPayload.put("deviceId", deviceId);
        respPayload.put("clientId", clientId);
        respPayload.put("clientCredential", credential);
        respPayload.put("pairedAtEpochSec", pairedAtEpochSec);

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("v", RemoteProtocolV1Codec.PROTOCOL_VERSION);
        resp.put("type", "pair.approved");
        resp.put("payload", respPayload);
        RemoteProtocolV1Codec.writeFrame(tls.getOutputStream(), resp);
        notifyPairingCompleted(clientId, clientName, true);
    }

    private void notifyPairingCompleted(String clientId, String clientName, boolean approved) {
        if (delegate != null) {
            try {
                delegate.onPairingCompleted(clientId, clientName, approved);
            } catch (RuntimeException ignored) {}
        }
    }

    private ActiveSession handleAuthHello(SSLSocket tls, Map<String, Object> msg)
            throws IOException, RemoteProtocolV1Codec.ProtocolException {
        Integer ver = RemoteProtocolV1Codec.asExactInt(msg, "v");
        if (ver == null || ver != RemoteProtocolV1Codec.PROTOCOL_VERSION) {
            sendSimpleReject(tls, "auth.rejected", "invalid_payload");
            return null;
        }
        BigInteger seq;
        try {
            seq = RemoteProtocolV1Codec.parseSeq(msg.get("seq"));
        } catch (RemoteProtocolV1Codec.ProtocolException e) {
            sendSimpleReject(tls, "auth.rejected", "invalid_payload");
            return null;
        }
        if (!BigInteger.ONE.equals(seq)) {
            sendSimpleReject(tls, "auth.rejected", "invalid_payload");
            return null;
        }
        Map<String, Object> payload = RemoteProtocolV1Codec.asObject(msg, "payload");
        if (payload == null) {
            sendSimpleReject(tls, "auth.rejected", "invalid_payload");
            return null;
        }
        String clientId = RemoteProtocolV1Codec.asString(payload, "clientId");
        String credential = RemoteProtocolV1Codec.asString(payload, "clientCredential");
        String platform = RemoteProtocolV1Codec.asString(payload, "clientPlatform");
        if (platform == null) platform = "cli";
        if (!RemoteProtocolV1Codec.isValidUuid(clientId)
                || !RemoteProtocolV1Codec.isValidToken32(credential)
                || !RemoteProtocolV1Codec.VALID_CLIENT_PLATFORMS.contains(platform)) {
            sendSimpleReject(tls, "auth.rejected", "invalid_payload");
            return null;
        }

        ActiveSession session;
        ActiveSession superseded = null;
        synchronized (lock) {
            PairedClient rec = pairedClients.get(clientId);
            if (rec == null) {
                sendSimpleReject(tls, "auth.rejected", "unauthorized");
                return null;
            }
            if (rec.revoked) {
                sendSimpleReject(tls, "auth.rejected", "credential_revoked");
                return null;
            }
            if (!RemoteProtocolV1Codec.constantTimeEquals(
                    RemoteProtocolV1Codec.sha256HexAscii(credential), rec.credentialHash)) {
                sendSimpleReject(tls, "auth.rejected", "unauthorized");
                return null;
            }
            if (activeSession != null && !clientId.equals(activeSession.clientId)) {
                sendSimpleReject(tls, "auth.rejected", "busy");
                return null;
            }
            if (activeSession != null) {
                superseded = activeSession;
            }
            epochCounter++;
            session = new ActiveSession(
                    RemoteProtocolV1Codec.generateHex(16),
                    epochCounter,
                    clientId,
                    rec.clientName,
                    tls,
                    clock.monoMs());
            activeSession = session;
        }
        if (superseded != null) {
            closeAsync(superseded.socket);
        }

        Map<String, Object> limits = new LinkedHashMap<>();
        limits.put("maxFrameBytes", RemoteProtocolV1Codec.MAX_FRAME_BYTES);
        limits.put("maxTextUtf8Bytes", RemoteProtocolV1Codec.MAX_TEXT_UTF8_BYTES);
        limits.put("maxInFlight", 4);
        limits.put("maxCommandsPerSec", RemoteProtocolV1Codec.MAX_COMMANDS_PER_SEC);
        limits.put("dedupCacheSize", RemoteProtocolV1Codec.DEDUP_CACHE_SIZE);

        Map<String, Object> ackPayload = new LinkedHashMap<>();
        ackPayload.put("deviceId", deviceId);
        ackPayload.put("targetApp", targetApp);
        ackPayload.put("appVersion", appVersion);
        ackPayload.put("platform", "android-tv");
        ackPayload.put("heartbeatIntervalMs", RemoteProtocolV1Codec.DEFAULT_HEARTBEAT_MS);
        ackPayload.put("idleTimeoutMs", idleTimeoutMs);
        ackPayload.put("limits", limits);

        Map<String, Object> helloAck = new LinkedHashMap<>();
        helloAck.put("v", RemoteProtocolV1Codec.PROTOCOL_VERSION);
        helloAck.put("sessionId", session.sessionId);
        helloAck.put("epoch", session.epoch);
        helloAck.put("type", "hello.ack");
        helloAck.put("payload", ackPayload);

        Map<String, Object> initialState = delegate != null ? delegate.readStatePayload() : Collections.emptyMap();
        Map<String, Object> stateUpdate = new LinkedHashMap<>();
        stateUpdate.put("v", RemoteProtocolV1Codec.PROTOCOL_VERSION);
        stateUpdate.put("sessionId", session.sessionId);
        stateUpdate.put("epoch", session.epoch);
        stateUpdate.put("type", "state.update");
        stateUpdate.put("payload", initialState);

        writeSessionFrame(session, helloAck);
        writeSessionFrame(session, stateUpdate);
        notifyActiveSessionChanged(session.clientId, session.clientName);
        return session;
    }

    private void serveAuthenticatedLoop(ActiveSession session)
            throws IOException, RemoteProtocolV1Codec.ProtocolException {
        while (running.get()) {
            long deadline;
            synchronized (lock) {
                if (activeSession != session) return;
                deadline = session.lastActiveMs + idleTimeoutMs;
            }
            Map<String, Object> msg = readFrameUntil(session.socket, deadline);
            if (msg == null) return;
            long recvMs = clock.monoMs();
            synchronized (lock) {
                if (activeSession != session) return;
                framesReceivedTotal.incrementAndGet();
                session.lastActiveMs = recvMs;
            }
            if (dispatchAuthenticatedMessage(session, msg, recvMs)) {
                return;
            }
        }
    }

    private boolean dispatchAuthenticatedMessage(ActiveSession session, Map<String, Object> msg, long recvMs)
            throws IOException, RemoteProtocolV1Codec.ProtocolException {
        String cmdType = RemoteProtocolV1Codec.asString(msg, "type");
        String cmdId = RemoteProtocolV1Codec.asString(msg, "commandId");
        Object rawSeqObj = msg.get("seq");
        String rawSeqStr = rawSeqObj instanceof String ? (String) rawSeqObj : "0";

        Integer ver = RemoteProtocolV1Codec.asExactInt(msg, "v");
        String sid = RemoteProtocolV1Codec.asString(msg, "sessionId");
        Integer ep = RemoteProtocolV1Codec.asExactInt(msg, "epoch");
        if (ver == null || ver != RemoteProtocolV1Codec.PROTOCOL_VERSION
                || !session.sessionId.equals(sid)
                || ep == null || ep != session.epoch
                || cmdType == null) {
            sendAck(session, rawSeqStr, cmdId, "rejected", "invalid_payload", null);
            return false;
        }

        BigInteger seq;
        try {
            seq = RemoteProtocolV1Codec.parseSeq(rawSeqObj);
        } catch (RemoteProtocolV1Codec.ProtocolException e) {
            sendAck(session, rawSeqStr, cmdId, "rejected", "invalid_payload", null);
            return false;
        }

        Map<String, Object> payload = RemoteProtocolV1Codec.asObject(msg, "payload");
        if (payload == null) {
            sendAck(session, rawSeqStr, cmdId, "rejected", "invalid_payload", null);
            return false;
        }

        if ("ping".equals(cmdType)) {
            synchronized (lock) {
                if (activeSession != session) return true;
                if (seq.compareTo(session.highWaterSeq) <= 0) {
                    sendAck(session, rawSeqStr, cmdId, "rejected", "replay", null);
                    return false;
                }
                Long clientMono = payload.containsKey("clientMonoMs")
                        ? RemoteProtocolV1Codec.asExactLong(payload, "clientMonoMs")
                        : Long.valueOf(0L);
                if (clientMono == null || clientMono < 0L) {
                    sendAck(session, rawSeqStr, cmdId, "rejected", "invalid_payload", null);
                    return false;
                }
                session.highWaterSeq = seq;
                Map<String, Object> pongPayload = new LinkedHashMap<>();
                pongPayload.put("clientMonoMs", clientMono);
                pongPayload.put("serverMonoMs", clock.monoMs());
                Map<String, Object> pong = new LinkedHashMap<>();
                pong.put("v", RemoteProtocolV1Codec.PROTOCOL_VERSION);
                pong.put("sessionId", session.sessionId);
                pong.put("epoch", session.epoch);
                pong.put("type", "pong");
                pong.put("payload", pongPayload);
                writeSessionFrame(session, pong);
                return false;
            }
        }

        if (!RemoteProtocolV1Codec.isValidUuid(cmdId)) {
            sendAck(session, rawSeqStr, cmdId, "rejected", "invalid_payload", null);
            return false;
        }

        int deadlineMs = RemoteProtocolV1Codec.DEFAULT_DEADLINE_MS;
        if (msg.containsKey("deadlineMs")) {
            Integer parsedDeadline = RemoteProtocolV1Codec.asExactInt(msg, "deadlineMs");
            if (parsedDeadline == null || parsedDeadline < 1 || parsedDeadline > RemoteProtocolV1Codec.MAX_DEADLINE_MS) {
                sendAck(session, rawSeqStr, cmdId, "rejected", "invalid_payload", null);
                return false;
            }
            deadlineMs = parsedDeadline;
        }

        String digest = RemoteProtocolV1Codec.canonicalPayloadDigest(cmdType, payload);

        synchronized (lock) {
            if (activeSession != session) return true;
            DedupEntry cached = session.dedup.get(cmdId);
            if (cached != null) {
                if (!cached.canonicalDigest.equals(digest)) {
                    sendAck(session, rawSeqStr, cmdId, "rejected", "conflict_id", null);
                    return false;
                }
                if (!cached.origSeq.equals(seq)) {
                    sendAck(session, rawSeqStr, cmdId, "rejected", "replay", null);
                    return false;
                }
                writeSessionFrame(session, cached.cachedAck);
                return false;
            }

            if (seq.compareTo(session.highWaterSeq) <= 0) {
                sendAck(session, rawSeqStr, cmdId, "rejected", "replay", null);
                return false;
            }

            long cutoff = recvMs - 1000L;
            while (!session.cmdTimestampsMs.isEmpty() && session.cmdTimestampsMs.peekFirst() <= cutoff) {
                session.cmdTimestampsMs.pollFirst();
            }
            if (session.cmdTimestampsMs.size() >= RemoteProtocolV1Codec.MAX_COMMANDS_PER_SEC) {
                sendAck(session, rawSeqStr, cmdId, "rejected", "rate_limited", null);
                return false;
            }
            session.cmdTimestampsMs.addLast(recvMs);
            session.highWaterSeq = seq;
        }

        int delay = preExecuteDelayMs;
        if (delay > 0) {
            try {
                Thread.sleep(delay);
            } catch (InterruptedException ignored) {}
        }

        synchronized (lock) {
            if (activeSession != session) return true;
            if (clock.monoMs() - recvMs >= deadlineMs) {
                Map<String, Object> ack = sendAck(session, seq.toString(), cmdId, "rejected", "expired", null);
                cacheDedupLocked(session, cmdId, seq, digest, ack);
                return false;
            }
        }

        if ("session.close".equals(cmdType)) {
            if (payload.containsKey("reason")) {
                String reason = RemoteProtocolV1Codec.asString(payload, "reason");
                if (reason == null || reason.length() > 64) {
                    Map<String, Object> ack = sendAck(session, seq.toString(), cmdId, "rejected", "invalid_payload", null);
                    synchronized (lock) {
                        cacheDedupLocked(session, cmdId, seq, digest, ack);
                    }
                    return false;
                }
            }
            Map<String, Object> closedData = new LinkedHashMap<>();
            closedData.put("closed", Boolean.TRUE);
            Map<String, Object> ack = sendAck(session, seq.toString(), cmdId, "applied", null, closedData);
            synchronized (lock) {
                cacheDedupLocked(session, cmdId, seq, digest, ack);
            }
            return true;
        }

        CommandResult res = delegate.executeCommand(cmdType, payload, recvMs, deadlineMs);

        synchronized (lock) {
            if (activeSession != session) return true;
            Map<String, Object> ack = buildAckFrame(
                    session, seq.toString(), cmdId, res.result, res.errorCode,
                    res.focusRevision, res.layoutRevision, res.stateRevision, res.data);
            cacheDedupLocked(session, cmdId, seq, digest, ack);
            writeSessionFrame(session, ack);
            return false;
        }
    }

    private void cacheDedupLocked(
            ActiveSession session, String cmdId, BigInteger seq, String digest, Map<String, Object> ack) {
        session.dedup.put(cmdId, new DedupEntry(seq, digest, ack));
        while (session.dedup.size() > RemoteProtocolV1Codec.DEDUP_CACHE_SIZE) {
            String oldestKey = session.dedup.keySet().iterator().next();
            session.dedup.remove(oldestKey);
        }
    }

    private Map<String, Object> sendAck(
            ActiveSession session,
            String seqStr,
            String cmdId,
            String result,
            String errorCode,
            Map<String, Object> data) throws IOException, RemoteProtocolV1Codec.ProtocolException {
        int f = delegate != null ? delegate.currentFocusRevision() : 1;
        int l = delegate != null ? delegate.currentLayoutRevision() : 1;
        int s = delegate != null ? delegate.currentStateRevision() : 1;
        Map<String, Object> ack = buildAckFrame(session, seqStr, cmdId, result, errorCode, f, l, s, data);
        writeSessionFrame(session, ack);
        return ack;
    }

    private static Map<String, Object> buildAckFrame(
            ActiveSession session,
            String seqStr,
            String cmdId,
            String result,
            String errorCode,
            int focusRev,
            int layoutRev,
            int stateRev,
            Map<String, Object> data) {
        Map<String, Object> ackPayload = new LinkedHashMap<>();
        ackPayload.put("seq", seqStr);
        ackPayload.put("commandId", cmdId);
        ackPayload.put("result", result);
        ackPayload.put("errorCode", errorCode);
        ackPayload.put("focusRevision", focusRev);
        ackPayload.put("layoutRevision", layoutRev);
        ackPayload.put("stateRevision", stateRev);
        ackPayload.put("data", data == null ? new LinkedHashMap<String, Object>() : data);

        Map<String, Object> ack = new LinkedHashMap<>();
        ack.put("v", RemoteProtocolV1Codec.PROTOCOL_VERSION);
        ack.put("sessionId", session.sessionId);
        ack.put("epoch", session.epoch);
        ack.put("type", "ack");
        ack.put("payload", ackPayload);
        return ack;
    }

    private void sendSimpleReject(SSLSocket tls, String type, String errorCode)
            throws IOException, RemoteProtocolV1Codec.ProtocolException {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("errorCode", errorCode);
        Map<String, Object> msg = new LinkedHashMap<>();
        msg.put("v", RemoteProtocolV1Codec.PROTOCOL_VERSION);
        msg.put("type", type);
        msg.put("payload", payload);
        RemoteProtocolV1Codec.writeFrame(tls.getOutputStream(), msg);
    }

    private void writeSessionFrame(ActiveSession session, Map<String, Object> frame)
            throws IOException, RemoteProtocolV1Codec.ProtocolException {
        synchronized (session.writeLock) {
            RemoteProtocolV1Codec.writeFrame(session.socket.getOutputStream(), frame);
        }
    }

    private void closeAsync(final java.io.Closeable closeable) {
        if (closeable == null) return;
        try {
            closeExecutor.execute(() -> closeQuietly(closeable));
        } catch (RuntimeException ignored) {
            Thread fallback = new Thread(() -> closeQuietly(closeable), "marco-remote-close-fb");
            fallback.setDaemon(true);
            fallback.start();
        }
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c == null) return;
        if (c instanceof Socket) {
            try { ((Socket) c).shutdownInput(); } catch (Exception ignored) {}
            try { ((Socket) c).shutdownOutput(); } catch (Exception ignored) {}
        }
        try {
            c.close();
        } catch (Exception ignored) {}
    }
}
