// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.File;
import java.math.BigInteger;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.security.auth.x500.X500Principal;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Coordinates MarcoRemote Protocol v1.0 server lifecycle, persistent EC P-256 TLS identity
 * (AndroidKeyStore primary with private PKCS12 fallback), NSD/mDNS advertisement, paired client
 * credential-hash persistence, and HomeView synchronization hooks.
 *
 * Completely isolated from PhoneHttp/PhoneManager and CastManager (separate port, separate
 * SharedPreferences excluded from BackupStore, separate TLS identity).
 */
final class RemoteControlManager implements RemoteSessionServer.Delegate {
    static final String PREFS_NAME = "marco_remote_v1";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_DEVICE_ID = "device_id";
    private static final String KEY_PAIRED_CLIENTS = "paired_clients";
    private static final String KEY_FALLBACK_PASS = "fallback_ks_pass";
    private static final int PREFERRED_PORT = 19527;
    private static final String MDNS_SERVICE_TYPE = "_marco-tv-remote._tcp.";

    private final MainActivity host;
    private final SharedPreferences prefs;
    private final RemoteSessionServer.Clock clock = SystemClock::elapsedRealtime;
    private final RemoteTvFocusAdapter focusAdapter;
    private final RemotePairingDialog pairingDialog;
    private final ExecutorService lifecycleExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "marco-remote-lifecycle");
        t.setDaemon(true);
        return t;
    });

    private volatile RemoteSessionServer server;
    private volatile String cachedFp = "";
    private volatile boolean destroyed;
    private NsdManager nsdManager;
    private NsdManager.RegistrationListener nsdListener;

    RemoteControlManager(MainActivity host) {
        this.host = host;
        this.prefs = host.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.focusAdapter = new RemoteTvFocusAdapter(host, clock);
        this.pairingDialog = new RemotePairingDialog(host, this);
        if (isEnabled()) {
            startAsync();
        }
    }

    boolean isEnabled() {
        return prefs.getBoolean(KEY_ENABLED, true);
    }

    boolean isRunning() {
        RemoteSessionServer s = server;
        return s != null && s.isRunning();
    }

    int port() {
        RemoteSessionServer s = server;
        return s != null ? s.port() : 0;
    }

    String connectedClientName() {
        RemoteSessionServer s = server;
        return s != null ? s.connectedClientName() : null;
    }

    String fingerprintPreview() {
        String fp = cachedFp;
        if (fp == null || fp.length() < 16) return "";
        return fp.substring(0, 4) + " " + fp.substring(4, 8) + " "
                + fp.substring(8, 12) + " " + fp.substring(12, 16) + "…";
    }

    String settingsSummary() {
        if (!isEnabled()) return "已关闭";
        String connected = connectedClientName();
        if (connected != null && !connected.isEmpty()) return "已连接 · " + connected;
        int count = activePairedClients().size();
        if (isRunning()) {
            return count > 0 ? "已就绪 · " + count + " 台已配对" : "扫码配对";
        }
        return "待联网启动";
    }

    void show() {
        pairingDialog.showHub();
    }

    void showPairingQr() {
        pairingDialog.showPairingQr();
    }

    void setEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply();
        if (enabled) {
            startAsync();
        } else {
            stopServerAsync();
        }
    }

    boolean ensureStartedSync() {
        if (isRunning()) return true;
        final CountDownLatch latch = new CountDownLatch(1);
        try {
            lifecycleExecutor.execute(() -> {
                try {
                    startServerInternal();
                } finally {
                    latch.countDown();
                }
            });
            latch.await(4000L, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {}
        return isRunning();
    }

    String openPairingWindow() throws RemoteProtocolV1Codec.ProtocolException {
        RemoteSessionServer s = server;
        if (s == null || !s.isRunning()) {
            throw new RemoteProtocolV1Codec.ProtocolException("unauthorized", "remote server not running");
        }
        String lanHost = resolveLanIp();
        if (lanHost == null) {
            throw new RemoteProtocolV1Codec.ProtocolException("invalid_host", "no LAN IP available");
        }
        return s.openPairingWindow(lanHost, false);
    }

    void closePairingWindow() {
        RemoteSessionServer s = server;
        if (s != null) s.closePairingWindow();
    }

    long pairingRemainingMs() {
        RemoteSessionServer s = server;
        return s != null ? s.pairingRemainingMs() : 0L;
    }

    List<RemoteSessionServer.PairedClient> activePairedClients() {
        RemoteSessionServer s = server;
        if (s != null) return s.activePairedClients();
        ArrayList<RemoteSessionServer.PairedClient> out = new ArrayList<>();
        for (RemoteSessionServer.PairedClient c : loadPairedClients()) {
            if (!c.revoked) out.add(c);
        }
        return out;
    }

    void revokeClient(String clientId) {
        RemoteSessionServer s = server;
        if (s != null) {
            s.revokeClient(clientId);
        } else {
            List<RemoteSessionServer.PairedClient> all = loadPairedClients();
            for (RemoteSessionServer.PairedClient c : all) {
                if (clientId != null && clientId.equals(c.clientId)) c.revoked = true;
            }
            savePairedClients(all);
        }
    }

    void clearAllPaired() {
        RemoteSessionServer s = server;
        if (s != null) {
            s.clearAllPaired();
        } else {
            List<RemoteSessionServer.PairedClient> all = loadPairedClients();
            for (RemoteSessionServer.PairedClient c : all) c.revoked = true;
            savePairedClients(all);
        }
    }

    // ---- Activity & HomeView synchronization hooks ----

    void onLocalFocusChanged() {
        focusAdapter.onLocalFocusChanged();
    }

    void onLayoutChanged() {
        focusAdapter.onLayoutChanged();
    }

    void onSurfaceChanged() {
        focusAdapter.onSurfaceChanged();
    }

    void onActivityResume() {
        if (isEnabled() && !isRunning()) {
            startAsync();
        }
        focusAdapter.onSurfaceChanged();
    }

    void onActivityPause() {
        focusAdapter.onSurfaceChanged();
    }

    void onActivityStop() {
        RemoteSessionServer s = server;
        if (s != null) {
            s.closePairingWindow();
            s.dropActiveSession();
        }
    }

    void destroy() {
        destroyed = true;
        unregisterMdns();
        RemoteSessionServer s = server;
        server = null;
        focusAdapter.attachServer(null);
        if (s != null) {
            s.stop();
        }
        lifecycleExecutor.shutdown();
    }

    // ---- RemoteSessionServer.Delegate ----

    @Override public boolean requestPairApproval(String clientId, String clientName, long remainingWindowMs) {
        return pairingDialog.promptPairApprovalBlocking(clientName, remainingWindowMs);
    }

    @Override public Map<String, Object> readStatePayload() {
        return focusAdapter.readStatePayloadThreadSafe();
    }

    @Override public int currentFocusRevision() {
        return focusAdapter.focusRevision();
    }

    @Override public int currentLayoutRevision() {
        return focusAdapter.layoutRevision();
    }

    @Override public int currentStateRevision() {
        return focusAdapter.stateRevision();
    }

    @Override public RemoteSessionServer.CommandResult executeCommand(
            String cmdType, Map<String, Object> payload, long recvMonoMs, int deadlineMs) {
        return focusAdapter.executeCommandFromServerThread(cmdType, payload, recvMonoMs, deadlineMs);
    }

    @Override public void onPairedClientsChanged(List<RemoteSessionServer.PairedClient> clients) {
        savePairedClients(clients);
    }

    @Override public void onActiveSessionChanged(String clientId, String clientName) {
        if (clientName != null && !clientName.isEmpty()) {
            host.handler.post(() -> {
                if (!host.isDestroyed() && host.foreground) {
                    host.toast("手机遥控已连接：" + clientName);
                }
            });
        }
    }

    @Override public void onPairingCompleted(String clientId, String clientName, boolean approved) {
        pairingDialog.onPairingCompletedUi(clientName, approved);
    }

    // ---- Startup / Identity / mDNS ----

    private void startAsync() {
        if (destroyed) return;
        try {
            lifecycleExecutor.execute(this::startServerInternal);
        } catch (RuntimeException ignored) {}
    }

    private void stopServerAsync() {
        try {
            lifecycleExecutor.execute(() -> {
                unregisterMdns();
                RemoteSessionServer old = server;
                server = null;
                focusAdapter.attachServer(null);
                if (old != null) old.stop();
            });
        } catch (RuntimeException ignored) {}
    }

    private void startServerInternal() {
        if (destroyed || !isEnabled() || isRunning()) return;
        try {
            String deviceId = ensureDeviceId();
            RemoteSelfSignedCert.Identity identity = loadOrCreateIdentity();
            cachedFp = identity.fingerprintSha256;
            List<RemoteSessionServer.PairedClient> stored = loadPairedClients();
            RemoteSessionServer srv = new RemoteSessionServer(
                    deviceId,
                    "marcotv",
                    ProjectInfo.VERSION,
                    identity,
                    this,
                    stored,
                    clock,
                    RemoteProtocolV1Codec.DEFAULT_IDLE_TIMEOUT_MS,
                    RemoteProtocolV1Codec.DEFAULT_PAIR_WINDOW_MS,
                    false);
            srv.start(InetAddress.getByAddress(new byte[]{0, 0, 0, 0}), PREFERRED_PORT);
            if (destroyed || !isEnabled()) {
                srv.stop();
                return;
            }
            server = srv;
            focusAdapter.attachServer(srv);
            registerMdns(deviceId, srv.port());
            android.util.Log.i("MarcoTVRemote", "Protocol v1.0 TLS server listening on port " + srv.port());
        } catch (Exception e) {
            android.util.Log.w("MarcoTVRemote", "Unable to start remote server: " + e.getClass().getSimpleName());
        }
    }

    private String ensureDeviceId() {
        String existing = prefs.getString(KEY_DEVICE_ID, "");
        if (RemoteProtocolV1Codec.isValidUuid(existing)) return existing;
        String fresh = UUID.randomUUID().toString().toLowerCase(Locale.ROOT);
        prefs.edit().putString(KEY_DEVICE_ID, fresh).apply();
        return fresh;
    }

    private RemoteSelfSignedCert.Identity loadOrCreateIdentity() throws Exception {
        // 1. Primary path: hardware/OS-backed AndroidKeyStore EC P-256 self-signed cert
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            PrivateKey priv = (PrivateKey) ks.getKey(RemoteSelfSignedCert.ALIAS, null);
            X509Certificate cert = (X509Certificate) ks.getCertificate(RemoteSelfSignedCert.ALIAS);
            if (priv == null || cert == null
                    || !RemoteSelfSignedCert.isCertificateUsable(cert)
                    || !RemoteSelfSignedCert.verifySigningWorks(priv, cert)) {
                if (ks.containsAlias(RemoteSelfSignedCert.ALIAS)) {
                    ks.deleteEntry(RemoteSelfSignedCert.ALIAS);
                }
                long now = System.currentTimeMillis();
                Date notBefore = new Date(now - 24L * 60L * 60L * 1000L);
                Date notAfter = new Date(now + 10L * 365L * 24L * 60L * 60L * 1000L);
                byte[] serialBytes = new byte[16];
                new SecureRandom().nextBytes(serialBytes);
                serialBytes[0] &= 0x7F;
                if (serialBytes[0] == 0) serialBytes[0] = 1;
                KeyPairGenerator kpg = KeyPairGenerator.getInstance(
                        KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
                KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                        RemoteSelfSignedCert.ALIAS, KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                        .setDigests(
                                KeyProperties.DIGEST_SHA256,
                                KeyProperties.DIGEST_SHA384,
                                KeyProperties.DIGEST_SHA512,
                                KeyProperties.DIGEST_NONE)
                        .setCertificateSubject(new X500Principal("CN=MarcoTV-Remote"))
                        .setCertificateSerialNumber(new BigInteger(1, serialBytes))
                        .setCertificateNotBefore(notBefore)
                        .setCertificateNotAfter(notAfter)
                        .build();
                kpg.initialize(spec);
                kpg.generateKeyPair();
                priv = (PrivateKey) ks.getKey(RemoteSelfSignedCert.ALIAS, null);
                cert = (X509Certificate) ks.getCertificate(RemoteSelfSignedCert.ALIAS);
            }
            if (priv != null && cert != null && RemoteSelfSignedCert.verifySigningWorks(priv, cert)) {
                return new RemoteSelfSignedCert.Identity(priv, cert);
            }
        } catch (Throwable keystoreFailure) {
            android.util.Log.w("MarcoTVRemote", "AndroidKeyStore unavailable, falling back to private PKCS12");
        }

        // 2. Fallback path: app-private no_backup PKCS12 (for broken Keymaster TV ROMs)
        String pass = prefs.getString(KEY_FALLBACK_PASS, "");
        if (pass == null || pass.length() < 32) {
            pass = RemoteProtocolV1Codec.generateToken32();
            prefs.edit().putString(KEY_FALLBACK_PASS, pass).apply();
        }
        File dir = host.getNoBackupFilesDir();
        File ksFile = new File(dir, "marco_remote_v1_identity.p12");
        return RemoteSelfSignedCert.loadOrCreatePkcs12(ksFile, pass.toCharArray(), "MarcoTV-Remote");
    }

    private void registerMdns(String deviceId, int port) {
        unregisterMdns();
        if (port <= 0) return;
        try {
            NsdManager nm = (NsdManager) host.getApplicationContext().getSystemService(Context.NSD_SERVICE);
            if (nm == null) return;
            NsdServiceInfo info = new NsdServiceInfo();
            info.setServiceName("MarcoTV-" + deviceId.substring(0, 8));
            info.setServiceType(MDNS_SERVICE_TYPE);
            info.setPort(port);
            info.setAttribute("v", "1");
            info.setAttribute("app", "marcotv");
            info.setAttribute("deviceId", deviceId);
            String modelName = Build.MODEL != null && !Build.MODEL.trim().isEmpty()
                    ? ("Marco TV (" + Build.MODEL.trim() + ")")
                    : "Marco TV";
            if (modelName.length() > 40) modelName = modelName.substring(0, 40);
            info.setAttribute("name", modelName);

            NsdManager.RegistrationListener listener = new NsdManager.RegistrationListener() {
                @Override public void onRegistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {}
                @Override public void onUnregistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {}
                @Override public void onServiceRegistered(NsdServiceInfo serviceInfo) {}
                @Override public void onServiceUnregistered(NsdServiceInfo serviceInfo) {}
            };
            nsdManager = nm;
            nsdListener = listener;
            nm.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener);
        } catch (Throwable ignored) {
            nsdListener = null;
        }
    }

    private void unregisterMdns() {
        NsdManager nm = nsdManager;
        NsdManager.RegistrationListener listener = nsdListener;
        nsdListener = null;
        if (nm != null && listener != null) {
            try {
                nm.unregisterService(listener);
            } catch (Throwable ignored) {}
        }
    }

    private String resolveLanIp() {
        String ipv6Fallback = null;
        try {
            ConnectivityManager cm = (ConnectivityManager) host.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                for (Network n : cm.getAllNetworks()) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                    LinkProperties link = cm.getLinkProperties(n);
                    if (caps == null || link == null) continue;
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
                    if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                            && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                        continue;
                    }
                    for (LinkAddress la : link.getLinkAddresses()) {
                        InetAddress addr = la.getAddress();
                        if (!RemoteProtocolV1Codec.isAllowedLanAddress(addr, false)) continue;
                        if (addr instanceof Inet4Address) {
                            return addr.getHostAddress();
                        }
                        if (addr instanceof Inet6Address && ipv6Fallback == null) {
                            String raw = addr.getHostAddress();
                            if (raw != null) {
                                int pct = raw.indexOf('%');
                                if (pct >= 0) raw = raw.substring(0, pct);
                                ipv6Fallback = raw;
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return ipv6Fallback;
    }

    private List<RemoteSessionServer.PairedClient> loadPairedClients() {
        String raw = prefs.getString(KEY_PAIRED_CLIENTS, "[]");
        if (raw == null || raw.isEmpty()) return Collections.emptyList();
        ArrayList<RemoteSessionServer.PairedClient> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                String cid = obj.optString("clientId", "");
                String name = obj.optString("clientName", "");
                String hash = obj.optString("credentialHash", "");
                long pairedAt = obj.optLong("pairedAtEpochSec", 0L);
                boolean revoked = obj.optBoolean("revoked", false);
                if (RemoteProtocolV1Codec.isValidUuid(cid) && RemoteProtocolV1Codec.isValidFp(hash)) {
                    out.add(new RemoteSessionServer.PairedClient(
                            cid, name.isEmpty() ? "已配对手机" : name, hash, pairedAt, revoked));
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    private void savePairedClients(List<RemoteSessionServer.PairedClient> clients) {
        JSONArray arr = new JSONArray();
        if (clients != null) {
            for (RemoteSessionServer.PairedClient c : clients) {
                if (c == null) continue;
                try {
                    JSONObject obj = new JSONObject();
                    obj.put("clientId", c.clientId);
                    obj.put("clientName", c.clientName);
                    obj.put("credentialHash", c.credentialHash);
                    obj.put("pairedAtEpochSec", c.pairedAtEpochSec);
                    obj.put("revoked", c.revoked);
                    arr.put(obj);
                } catch (Exception ignored) {}
            }
        }
        prefs.edit().putString(KEY_PAIRED_CLIENTS, arr.toString()).apply();
    }
}
