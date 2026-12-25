// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedTrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * TLS root-CA and protocol compatibility layer for Android 6.0-15+ TVs.
 *
 * <p>Android 6.0-7.0 (API 23-24) lacks {@code ISRG Root X1} (Let's Encrypt, used by Open-Meteo and
 * wttr.in), and Android 6.0-11 lacks {@code HARICA TLS RSA Root CA 2021} (used by MET Norway).
 * In addition, because MarcoTV declares {@code @xml/network_security_config} with domain-specific
 * entries, Android 7.0+ {@code RootTrustManager} requires hostname-aware certificate verification
 * ({@link X509ExtendedTrustManager} {@code Socket}/{@code SSLEngine} overloads or Android's 3-arg
 * {@code checkServerTrusted(X509Certificate[], String, String)} reflection entry point).
 *
 * <p>This helper preserves strict X.509 chain validation, domain-specific network security config,
 * and {@link HttpsURLConnection}'s default hostname verification: it validates against the
 * platform trust store first (via hostname-aware entry points on API 24+ and standard entry points
 * on API 23) and falls back only to official pinned public root CAs ({@code ISRG Root X1} and
 * {@code HARICA TLS RSA Root CA 2021}), while ensuring {@code TLSv1.2}/{@code TLSv1.3} are enabled.
 */
final class LegacyTlsCompat {
    /** Official ISRG Root X1 (valid 2015-06-04 to 2035-06-04, SHA-1 CABD2A79A1076A31F21D253635CB039D4329A5E8). */
    static final String PEM_ISRG_ROOT_X1 =
            "-----BEGIN CERTIFICATE-----\n"
            + "MIIFazCCA1OgAwIBAgIRAIIQz7DSQONZRGPgu2OCiwAwDQYJKoZIhvcNAQELBQAwTzELMAkGA1UE\n"
            + "BhMCVVMxKTAnBgNVBAoTIEludGVybmV0IFNlY3VyaXR5IFJlc2VhcmNoIEdyb3VwMRUwEwYDVQQD\n"
            + "EwxJU1JHIFJvb3QgWDEwHhcNMTUwNjA0MTEwNDM4WhcNMzUwNjA0MTEwNDM4WjBPMQswCQYDVQQG\n"
            + "EwJVUzEpMCcGA1UEChMgSW50ZXJuZXQgU2VjdXJpdHkgUmVzZWFyY2ggR3JvdXAxFTATBgNVBAMT\n"
            + "DElTUkcgUm9vdCBYMTCCAiIwDQYJKoZIhvcNAQEBBQADggIPADCCAgoCggIBAK3oJHP0FDfzm54r\n"
            + "Vygch77ct984kIxuPOZXoHj3dcKi/vVqbvYATyjb3miGbESTtrFj/RQSa78f0uoxmyF+0TM8ukj1\n"
            + "3Xnfs7j/EvEhmkvBioZxaUpmZmyPfjxwv60pIgbz5MDmgK7iS4+3mX6UA5/TR5d8mUgjU+g4rk8K\n"
            + "b4Mu0UlXjIB0ttov0DiNewNwIRt18jA8+o+u3dpjq+sWT8KOEUt+zwvo/7V3LvSye0rgTBIlDHCN\n"
            + "Aymg4VMk7BPZ7hm/ELNKjD+Jo2FR3qyHB5T0Y3HsLuJvW5iB4YlcNHlsdu87kGJ55tukmi8mxdAQ\n"
            + "4Q7e2RCOFvu396j3x+UCB5iPNgiV5+I3lg02dZ77DnKxHZu8A/lJBdiB3QW0KtZB6awBdpUKD9jf\n"
            + "1b0SHzUvKBds0pjBqAlkd25HN7rOrFleaJ1/ctaJxQZBKT5ZPt0m9STJEadao0xAH0ahmbWnOlFu\n"
            + "hjuefXKnEgV4We0+UXgVCwOPjdAvBbI+e0ocS3MFEvzG6uBQE3xDk3SzynTnjh8BCNAw1FtxNrQH\n"
            + "usEwMFxIt4I7mKZ9YIqioymCzLq9gwQbooMDQaHWBfEbwrbwqHyGO0aoSCqI3Haadr8faqU9GY/r\n"
            + "OPNk3sgrDQoo//fb4hVC1CLQJ13hef4Y53CIrU7m2Ys6xt0nUW7/vGT1M0NPAgMBAAGjQjBAMA4G\n"
            + "A1UdDwEB/wQEAwIBBjAPBgNVHRMBAf8EBTADAQH/MB0GA1UdDgQWBBR5tFnme7bl5AFzgAiIyBpY\n"
            + "9umbbjANBgkqhkiG9w0BAQsFAAOCAgEAVR9YqbyyqFDQDLHYGmkgJykIrGF1XIpu+ILlaS/V9lZL\n"
            + "ubhzEFnTIZd+50xx+7LSYK05qAvqFyFWhfFQDlnrzuBZ6brJFe+GnY+EgPbk6ZGQ3BebYhtF8GaV\n"
            + "0nxvwuo77x/Py9auJ/GpsMiu/X1+mvoiBOv/2X/qkSsisRcOj/KKNFtY2PwByVS5uCbMiogziUwt\n"
            + "hDyC3+6WVwW6LLv3xLfHTjuCvjHIInNzktHCgKQ5ORAzI4JMPJ+GslWYHb4phowim57iaztXOoJw\n"
            + "TdwJx4nLCgdNbOhdjsnvzqvHu7UrTkXWStAmzOVyyghqpZXjFaH3pO3JLF+l+/+sKAIuvtd7u+Nx\n"
            + "e5AW0wdeRlN8NwdCjNPElpzVmbUq4JUagEiuTDkHzsxHpFKVK7q4+63SM1N95R1NbdWhscdCb+ZA\n"
            + "JzVcoyi3B43njTOQ5yOf+1CceWxG1bQVs5ZufpsMljq4Ui0/1lvh+wjChP4kqKOJ2qxq4RgqsahD\n"
            + "YVvTH9w7jXbyLeiNdd8XM2w9U/t7y0Ff/9yi0GE44Za4rF2LN9d11TPAmRGunUHBcnWEvgJBQl9n\n"
            + "JEiU0Zsnvgc/ubhPgXRR4Xq37Z0j4r7g1SgEEzwxA57demyPxgcYxn/eR44/KJ4EBs+lVDR3veyJ\n"
            + "m+kXQ99b21/+jh5Xos1AnX5iItreGCc=\n"
            + "-----END CERTIFICATE-----\n";

    /** Official HARICA TLS RSA Root CA 2021 (valid 2021-02-19 to 2045-02-13, SHA-1 022D0582FA88CE140C0679DE7F1410E945D7A56D). */
    static final String PEM_HARICA_ROOT_2021 =
            "-----BEGIN CERTIFICATE-----\n"
            + "MIIFpDCCA4ygAwIBAgIQOcqTHO9D88aOk8f0ZIk4fjANBgkqhkiG9w0BAQsFADBsMQswCQYDVQQG\n"
            + "EwJHUjE3MDUGA1UECgwuSGVsbGVuaWMgQWNhZGVtaWMgYW5kIFJlc2VhcmNoIEluc3RpdHV0aW9u\n"
            + "cyBDQTEkMCIGA1UEAwwbSEFSSUNBIFRMUyBSU0EgUm9vdCBDQSAyMDIxMB4XDTIxMDIxOTEwNTUz\n"
            + "OFoXDTQ1MDIxMzEwNTUzN1owbDELMAkGA1UEBhMCR1IxNzA1BgNVBAoMLkhlbGxlbmljIEFjYWRl\n"
            + "bWljIGFuZCBSZXNlYXJjaCBJbnN0aXR1dGlvbnMgQ0ExJDAiBgNVBAMMG0hBUklDQSBUTFMgUlNB\n"
            + "IFJvb3QgQ0EgMjAyMTCCAiIwDQYJKoZIhvcNAQEBBQADggIPADCCAgoCggIBAIvC569lmwVnlskN\n"
            + "JLnQDmT8zuIkGCyEf3dRywQRNrhe7Wlxp57kJQmXZ8FHws+RFjZiPTgE4VGC/6zStGndLuwRo0Xu\n"
            + "a2s7TL+MjaQenRG56Tj5eg4MmOIjHdFOY9TnuEFE+2uva9of08WRiFukiZLRgeaMOVig1mlDqa2Y\n"
            + "Ulhu2wr7a89o+uOkXjpFc5gH6l8Cct4MpbOfrqkdtx2z/IpZ525yZa31MJQjB/OCFks1mJxTuy/K\n"
            + "5FrZx40d/JiZ+yykgmvwKh+OC19xXFyuQnspiYHLA6OZyoieC0AJQTPb5lh6/a6ZcMBaD9YThnEv\n"
            + "dmn8kN3bLW7R8pv1GmuebxWMevBLKKAiOIAkbDakO/IwkfN4E8/BPzWr8R0RI7VDIp4BkrcYAuUR\n"
            + "0YLbFQDMYTfBKnya4dC6s1BG7oKsnTH4+yPiAwBIcKMJJnkVU2DzOFytOOqBAGMUuTNe3QvboEUH\n"
            + "GjMJ+E20pwKmafTCWQWIZYVWrkvL4N48fS0ayOn7H6NhStYqE613TBoYm5EPWNgGVMWX+Ko/IIqm\n"
            + "haZ39qb8HOLubpQzKoNQhArlT4b4UEV4AIHrW2jjJo3Me1xR9BQsQL4aYB16cmEdH2MtiKrOokWQ\n"
            + "CPxrvrNQKlr9qEgYRtaQQJKQCoReaDH46+0N0x3GfZkYVVYnZS6NRcUk7M7jAgMBAAGjQjBAMA8G\n"
            + "A1UdEwEB/wQFMAMBAf8wHQYDVR0OBBYEFApII6ZgpJIKM+qTW8VX6iVNvRLuMA4GA1UdDwEB/wQE\n"
            + "AwIBhjANBgkqhkiG9w0BAQsFAAOCAgEAPpBIqm5iFSVmewzVjIuJndftTgfvnNAUX15QvWiWkKQU\n"
            + "EapobQk1OUAJ2vQJLDSle1mESSmXdMgHHkdt8s4cUCbjnj1AUz/3f5Z2EMVGpdAgS1D0NTsY9FVq\n"
            + "QRtHBmg8uwkIYtlfVUKqrFOFrJVWNlar5AWMxajaH6NpvVMPxP/cyuN+8kyIhkdGGvMA9YCRotxD\n"
            + "QpSbIPDRzbLrLFPCU3hKTwSUQZqPJzLB5UkZv/HywouoCjkxKLR9YjYsTewfM7Z+d21+UPCfDtcR\n"
            + "j88YxeMn/ibvBZ3PzzfF0HvaO7AWhAw6k9a+F9sPPg4ZeAnHqQJyIkv3N3a6dcSFA1pj1bF1BcK5\n"
            + "vZStjBWZp5N99sXzqnTPBIWUmAD04vnKJGW/4GKvyMX6ssmeVkjaef2WdhW+o45WxLM0/L5H9MG0\n"
            + "qPzVMIho7suuyWPEdr6sOBjhXlzPrjoiUevRi7PzKzMHVIf6tLITe7pTBGIBnfHAT+7hOtSLIBD6\n"
            + "Alfm78ELt5BGnBkpjNxvoEppaZS3JGWg/6w/zgH7IS79aPib8qXPMThcFarmlwDB31qlpzmq6YR/\n"
            + "PFGoOtmUW4y/Twhx5duoXNTSpv4Ao8YWxw/ogM4cKGR0GQjTQuPOAF1/sdwTsOEFy9EgqoZ0njnn\n"
            + "kf3/W9b3raYvAwtt41dU63ZTGI0RmLo=\n"
            + "-----END CERTIFICATE-----\n";

    private static volatile SSLSocketFactory cachedFactory;
    private static volatile X509TrustManager cachedTrustManager;

    private LegacyTlsCompat() {}

    /** Applies the composite modern-CA + TLS 1.2+ SSLSocketFactory if {@code conn} is HTTPS. */
    static void configure(HttpURLConnection conn) {
        if (!(conn instanceof HttpsURLConnection)) return;
        SSLSocketFactory factory = sslSocketFactory();
        if (factory != null) {
            ((HttpsURLConnection) conn).setSSLSocketFactory(factory);
        }
    }

    static SSLSocketFactory sslSocketFactory() {
        SSLSocketFactory existing = cachedFactory;
        if (existing != null) return existing;
        synchronized (LegacyTlsCompat.class) {
            if (cachedFactory != null) return cachedFactory;
            try {
                X509TrustManager tm = compositeTrustManager();
                SSLContext ctx = SSLContext.getInstance("TLS");
                ctx.init(null, new TrustManager[]{tm}, new SecureRandom());
                cachedTrustManager = tm;
                cachedFactory = new ModernTlsSocketFactory(ctx.getSocketFactory());
            } catch (Exception ignored) {
                SSLSocketFactory def = (SSLSocketFactory) SSLSocketFactory.getDefault();
                cachedFactory = def != null ? new ModernTlsSocketFactory(def) : null;
            }
            return cachedFactory;
        }
    }

    static X509TrustManager trustManager() throws Exception {
        if (cachedTrustManager != null) return cachedTrustManager;
        sslSocketFactory();
        if (cachedTrustManager != null) return cachedTrustManager;
        return compositeTrustManager();
    }

    static List<X509Certificate> supplementalCertificates() throws Exception {
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        List<X509Certificate> certs = new ArrayList<X509Certificate>(2);
        certs.add(parsePem(cf, PEM_ISRG_ROOT_X1));
        certs.add(parsePem(cf, PEM_HARICA_ROOT_2021));
        return Collections.unmodifiableList(certs);
    }

    private static X509Certificate parsePem(CertificateFactory cf, String pem) throws CertificateException {
        ByteArrayInputStream in = new ByteArrayInputStream(pem.getBytes(StandardCharsets.US_ASCII));
        return (X509Certificate) cf.generateCertificate(in);
    }

    private static X509TrustManager findX509TrustManager(TrustManagerFactory tmf) throws CertificateException {
        for (TrustManager tm : tmf.getTrustManagers()) {
            if (tm instanceof X509TrustManager) {
                return (X509TrustManager) tm;
            }
        }
        throw new CertificateException("No X509TrustManager available");
    }

    static void requireValidChain(X509Certificate[] chain, String authType) throws CertificateException {
        if (chain == null || chain.length == 0) {
            throw new IllegalArgumentException("Empty or null certificate chain");
        }
        if (authType == null || authType.isEmpty()) {
            throw new IllegalArgumentException("Empty or null authType");
        }
        for (X509Certificate cert : chain) {
            if (cert == null) {
                throw new CertificateException("Certificate chain contains null entry");
            }
        }
    }

    private static boolean hasExtendedTrustManagerRuntime() {
        try {
            Class.forName("javax.net.ssl.X509ExtendedTrustManager");
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static X509TrustManager compositeTrustManager() throws Exception {
        TrustManagerFactory sysTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        sysTmf.init((KeyStore) null);
        final X509TrustManager systemTm = findX509TrustManager(sysTmf);

        KeyStore extraKs = KeyStore.getInstance(KeyStore.getDefaultType());
        extraKs.load(null, null);
        List<X509Certificate> extras = supplementalCertificates();
        for (int i = 0; i < extras.size(); i++) {
            extraKs.setCertificateEntry("marcotv_root_" + i, extras.get(i));
        }
        TrustManagerFactory extraTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        extraTmf.init(extraKs);
        final X509TrustManager extraTm = findX509TrustManager(extraTmf);

        return wrapCompositeTrustManagers(systemTm, extraTm);
    }

    /**
     * Builds a composite {@link X509TrustManager} (returning {@link X509ExtendedTrustManager}
     * whenever available on API 24+ / JDK 8+) that preserves Android 7+ hostname-aware
     * {@code RootTrustManager} checks before falling back to {@code extraTm}.
     */
    static X509TrustManager wrapCompositeTrustManagers(X509TrustManager systemTm, X509TrustManager extraTm) {
        List<X509Certificate> mergedIssuers = new ArrayList<X509Certificate>();
        X509Certificate[] sysIssuers = systemTm.getAcceptedIssuers();
        if (sysIssuers != null) mergedIssuers.addAll(Arrays.asList(sysIssuers));
        X509Certificate[] extIssuers = extraTm.getAcceptedIssuers();
        if (extIssuers != null) mergedIssuers.addAll(Arrays.asList(extIssuers));
        final X509Certificate[] issuersArray = mergedIssuers.toArray(new X509Certificate[0]);

        if (hasExtendedTrustManagerRuntime()) {
            return Api24Holder.create(systemTm, extraTm, issuersArray);
        }
        return new Api23CompositeTrustManager(systemTm, extraTm, issuersArray);
    }

    @SuppressWarnings("unchecked")
    static List<X509Certificate> checkServerTrustedWithHost(
            X509TrustManager tm, X509Certificate[] chain, String authType, String host)
            throws CertificateException {
        requireValidChain(chain, authType);
        // 1. Direct 3-arg reflection (supported by Android Conscrypt TrustManagerImpl & RootTrustManager)
        try {
            Method m = tm.getClass().getMethod(
                    "checkServerTrusted", X509Certificate[].class, String.class, String.class);
            Object res = m.invoke(tm, chain, authType, host);
            if (res instanceof List) {
                return (List<X509Certificate>) res;
            }
            return Arrays.asList(chain);
        } catch (NoSuchMethodException | IllegalAccessException ignored) {
            // Fall through to X509TrustManagerExtensions or standard 2-arg check
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause();
            if (cause instanceof CertificateException) {
                throw (CertificateException) cause;
            }
            if (cause instanceof RuntimeException && !"Stub!".equals(cause.getMessage())) {
                throw (RuntimeException) cause;
            }
        }
        // 2. Android framework X509TrustManagerExtensions (API 17+), loaded reflectively so
        //    pure-JDK offline transport tests compile without android.jar on the classpath.
        try {
            Class<?> extCls = Class.forName("android.net.http.X509TrustManagerExtensions");
            Object ext = extCls.getConstructor(X509TrustManager.class).newInstance(tm);
            Method check = extCls.getMethod(
                    "checkServerTrusted", X509Certificate[].class, String.class, String.class);
            Object res = check.invoke(ext, chain, authType, host);
            if (res instanceof List) {
                return (List<X509Certificate>) res;
            }
            return Arrays.asList(chain);
        } catch (ClassNotFoundException | NoSuchMethodException | IllegalAccessException
                | InstantiationException ignored) {
            // Pure-JDK host test without android.jar; fall through to standard JCA check
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause();
            if (cause instanceof CertificateException) {
                throw (CertificateException) cause;
            }
            if (cause instanceof RuntimeException) {
                String msg = cause.getMessage();
                if (msg == null || !msg.contains("Stub")) {
                    throw (RuntimeException) cause;
                }
            }
        }
        // 3. Standard JCA 2-arg fallback (API 23 or host JVM SunJSSE)
        tm.checkServerTrusted(chain, authType);
        return Arrays.asList(chain);
    }

    /** Public API-23 compatible composite trust manager exposing Android's 3-arg hostname hook. */
    public static final class Api23CompositeTrustManager implements X509TrustManager {
        private final X509TrustManager systemTm;
        private final X509TrustManager extraTm;
        private final X509Certificate[] issuers;

        Api23CompositeTrustManager(X509TrustManager systemTm, X509TrustManager extraTm,
                                   X509Certificate[] issuers) {
            this.systemTm = systemTm;
            this.extraTm = extraTm;
            this.issuers = issuers;
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            requireValidChain(chain, authType);
            systemTm.checkClientTrusted(chain, authType);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            requireValidChain(chain, authType);
            try {
                systemTm.checkServerTrusted(chain, authType);
            } catch (CertificateException primaryError) {
                try {
                    extraTm.checkServerTrusted(chain, authType);
                } catch (CertificateException ignoredSecondary) {
                    throw primaryError;
                }
            }
        }

        /** Android Conscrypt & X509TrustManagerExtensions hostname-aware reflection entry point. */
        public List<X509Certificate> checkServerTrusted(
                X509Certificate[] chain, String authType, String host) throws CertificateException {
            requireValidChain(chain, authType);
            try {
                return checkServerTrustedWithHost(systemTm, chain, authType, host);
            } catch (CertificateException primaryError) {
                try {
                    return checkServerTrustedWithHost(extraTm, chain, authType, host);
                } catch (CertificateException ignoredSecondary) {
                    throw primaryError;
                }
            }
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return issuers.clone();
        }
    }

    /** Lazy holder isolating {@link X509ExtendedTrustManager} class loading away from API 23 Dalvik/ART. */
    private static final class Api24Holder {
        static X509TrustManager create(X509TrustManager systemTm, X509TrustManager extraTm,
                                       X509Certificate[] issuers) {
            return new Api24CompositeTrustManager(systemTm, extraTm, issuers);
        }
    }

    /**
     * Public API-24+ {@link X509ExtendedTrustManager} preserving {@code Socket}, {@code SSLEngine},
     * and 3-arg {@code (chain, authType, host)} hostname-aware checks required by Android 7–15+
     * {@code RootTrustManager} when {@code network_security_config.xml} defines {@code <domain-config>}.
     */
    public static final class Api24CompositeTrustManager extends X509ExtendedTrustManager {
        private final X509TrustManager systemTm;
        private final X509TrustManager extraTm;
        private final X509Certificate[] issuers;

        Api24CompositeTrustManager(X509TrustManager systemTm, X509TrustManager extraTm,
                                   X509Certificate[] issuers) {
            this.systemTm = systemTm;
            this.extraTm = extraTm;
            this.issuers = issuers;
        }

        private static void checkServerWithSocket(
                X509TrustManager tm, X509Certificate[] chain, String authType, Socket socket)
                throws CertificateException {
            if (tm instanceof X509ExtendedTrustManager) {
                ((X509ExtendedTrustManager) tm).checkServerTrusted(chain, authType, socket);
                return;
            }
            String host = (socket instanceof SSLSocket && ((SSLSocket) socket).getHandshakeSession() != null)
                    ? ((SSLSocket) socket).getHandshakeSession().getPeerHost()
                    : (socket != null && socket.getInetAddress() != null ? socket.getInetAddress().getHostName() : null);
            if (host != null && !host.isEmpty()) {
                checkServerTrustedWithHost(tm, chain, authType, host);
            } else {
                tm.checkServerTrusted(chain, authType);
            }
        }

        private static void checkServerWithEngine(
                X509TrustManager tm, X509Certificate[] chain, String authType, SSLEngine engine)
                throws CertificateException {
            if (tm instanceof X509ExtendedTrustManager) {
                ((X509ExtendedTrustManager) tm).checkServerTrusted(chain, authType, engine);
                return;
            }
            String host = (engine != null && engine.getHandshakeSession() != null)
                    ? engine.getHandshakeSession().getPeerHost()
                    : (engine != null ? engine.getPeerHost() : null);
            if (host != null && !host.isEmpty()) {
                checkServerTrustedWithHost(tm, chain, authType, host);
            } else {
                tm.checkServerTrusted(chain, authType);
            }
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            requireValidChain(chain, authType);
            systemTm.checkClientTrusted(chain, authType);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket)
                throws CertificateException {
            requireValidChain(chain, authType);
            if (systemTm instanceof X509ExtendedTrustManager) {
                ((X509ExtendedTrustManager) systemTm).checkClientTrusted(chain, authType, socket);
            } else {
                systemTm.checkClientTrusted(chain, authType);
            }
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
                throws CertificateException {
            requireValidChain(chain, authType);
            if (systemTm instanceof X509ExtendedTrustManager) {
                ((X509ExtendedTrustManager) systemTm).checkClientTrusted(chain, authType, engine);
            } else {
                systemTm.checkClientTrusted(chain, authType);
            }
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            requireValidChain(chain, authType);
            try {
                systemTm.checkServerTrusted(chain, authType);
            } catch (CertificateException primaryError) {
                try {
                    extraTm.checkServerTrusted(chain, authType);
                } catch (CertificateException ignoredSecondary) {
                    throw primaryError;
                }
            }
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket)
                throws CertificateException {
            requireValidChain(chain, authType);
            try {
                checkServerWithSocket(systemTm, chain, authType, socket);
            } catch (CertificateException primaryError) {
                try {
                    checkServerWithSocket(extraTm, chain, authType, socket);
                } catch (CertificateException ignoredSecondary) {
                    throw primaryError;
                }
            }
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
                throws CertificateException {
            requireValidChain(chain, authType);
            try {
                checkServerWithEngine(systemTm, chain, authType, engine);
            } catch (CertificateException primaryError) {
                try {
                    checkServerWithEngine(extraTm, chain, authType, engine);
                } catch (CertificateException ignoredSecondary) {
                    throw primaryError;
                }
            }
        }

        /** Android Conscrypt & X509TrustManagerExtensions hostname-aware reflection entry point. */
        public List<X509Certificate> checkServerTrusted(
                X509Certificate[] chain, String authType, String host) throws CertificateException {
            requireValidChain(chain, authType);
            try {
                return checkServerTrustedWithHost(systemTm, chain, authType, host);
            } catch (CertificateException primaryError) {
                try {
                    return checkServerTrustedWithHost(extraTm, chain, authType, host);
                } catch (CertificateException ignoredSecondary) {
                    throw primaryError;
                }
            }
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return issuers.clone();
        }
    }

    /** Ensures TLSv1.2 and TLSv1.3 (when supported by Conscrypt) are enabled on legacy Android sockets. */
    static String[] selectModernProtocols(String[] supported, String[] currentlyEnabled) {
        if (supported == null || supported.length == 0) return currentlyEnabled;
        List<String> sup = Arrays.asList(supported);
        List<String> out = new ArrayList<String>();
        if (currentlyEnabled != null) {
            for (String p : currentlyEnabled) {
                if (p != null && !"SSLv3".equalsIgnoreCase(p) && !out.contains(p)) {
                    out.add(p);
                }
            }
        }
        for (String want : new String[]{"TLSv1.3", "TLSv1.2"}) {
            if (sup.contains(want) && !out.contains(want)) {
                out.add(want);
            }
        }
        return out.isEmpty() ? currentlyEnabled : out.toArray(new String[0]);
    }

    private static final class ModernTlsSocketFactory extends SSLSocketFactory {
        private final SSLSocketFactory delegate;

        ModernTlsSocketFactory(SSLSocketFactory delegate) {
            this.delegate = delegate;
        }

        private Socket upgrade(Socket socket) {
            if (socket instanceof SSLSocket) {
                SSLSocket ssl = (SSLSocket) socket;
                String[] next = selectModernProtocols(ssl.getSupportedProtocols(), ssl.getEnabledProtocols());
                if (next != null && next.length > 0) {
                    try {
                        ssl.setEnabledProtocols(next);
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
            return socket;
        }

        @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }
        @Override public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            return upgrade(delegate.createSocket(s, host, port, autoClose));
        }
        @Override public Socket createSocket(String host, int port) throws IOException {
            return upgrade(delegate.createSocket(host, port));
        }
        @Override public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            return upgrade(delegate.createSocket(host, port, localHost, localPort));
        }
        @Override public Socket createSocket(InetAddress host, int port) throws IOException {
            return upgrade(delegate.createSocket(host, port));
        }
        @Override public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            return upgrade(delegate.createSocket(address, port, localAddress, localPort));
        }
        @Override public Socket createSocket() throws IOException {
            return upgrade(delegate.createSocket());
        }
    }
}
