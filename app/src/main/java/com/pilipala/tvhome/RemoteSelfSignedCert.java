// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.X509ExtendedKeyManager;

/**
 * Pure JVM zero-dependency EC P-256 self-signed X.509 v3 certificate generator and TLS 1.2+
 * server SSLContext builder. Supports both externally supplied keypairs (such as AndroidKeyStore)
 * and file-backed PKCS12 fallback for non-Android tests or broken Keymaster firmware.
 */
final class RemoteSelfSignedCert {
    static final String ALIAS = "marco_remote_v1_tls_ec";
    private static final long VALIDITY_BEFORE_MS = 24L * 60L * 60L * 1000L;
    private static final long VALIDITY_AFTER_MS = 10L * 365L * 24L * 60L * 60L * 1000L;
    private static final SecureRandom RNG = new SecureRandom();

    private RemoteSelfSignedCert() {}

    static final class Identity {
        final PrivateKey privateKey;
        final X509Certificate certificate;
        final String fingerprintSha256;
        final SSLContext sslContext;

        Identity(PrivateKey privateKey, X509Certificate certificate) throws GeneralSecurityException {
            this.privateKey = privateKey;
            this.certificate = certificate;
            this.fingerprintSha256 = RemoteProtocolV1Codec.sha256Hex(certificate.getEncoded());
            this.sslContext = buildServerSslContext(privateKey, certificate);
        }
    }

    static Identity generateEphemeral(String commonName) throws GeneralSecurityException {
        KeyPair kp = generateEcP256KeyPair();
        X509Certificate cert = generateSelfSignedX509(kp, commonName);
        return new Identity(kp.getPrivate(), cert);
    }

    static Identity loadOrCreatePkcs12(File storeFile, char[] password, String commonName)
            throws GeneralSecurityException, IOException {
        if (storeFile != null && storeFile.isFile() && storeFile.length() > 0) {
            try {
                KeyStore ks = KeyStore.getInstance("PKCS12");
                try (FileInputStream fis = new FileInputStream(storeFile)) {
                    ks.load(fis, password);
                }
                PrivateKey key = (PrivateKey) ks.getKey(ALIAS, password);
                X509Certificate cert = (X509Certificate) ks.getCertificate(ALIAS);
                if (key != null && cert != null && isCertificateUsable(cert) && verifySigningWorks(key, cert)) {
                    return new Identity(key, cert);
                }
            } catch (Exception ignored) {
                // Regenerate cleanly if existing store is corrupt or expired.
            }
        }
        KeyPair kp = generateEcP256KeyPair();
        X509Certificate cert = generateSelfSignedX509(kp, commonName);
        if (storeFile != null) {
            File parent = storeFile.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            KeyStore ks = KeyStore.getInstance("PKCS12");
            ks.load(null, password);
            ks.setKeyEntry(ALIAS, kp.getPrivate(), password, new Certificate[]{cert});
            File tmp = new File(storeFile.getParentFile(), storeFile.getName() + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                ks.store(fos, password);
            }
            tmp.setReadable(false, false);
            tmp.setWritable(false, false);
            tmp.setReadable(true, true);
            tmp.setWritable(true, true);
            if (!tmp.renameTo(storeFile)) {
                try (FileOutputStream fos = new FileOutputStream(storeFile)) {
                    ks.store(fos, password);
                }
                tmp.delete();
            }
            storeFile.setReadable(false, false);
            storeFile.setWritable(false, false);
            storeFile.setReadable(true, true);
            storeFile.setWritable(true, true);
        }
        return new Identity(kp.getPrivate(), cert);
    }

    static boolean isCertificateUsable(X509Certificate cert) {
        if (cert == null) return false;
        long now = System.currentTimeMillis();
        Date notBefore = cert.getNotBefore();
        Date notAfter = cert.getNotAfter();
        if (notBefore == null || notAfter == null) return false;
        // Allow up to 24h clock skew before notBefore; regenerate if expiring within 7 days.
        long sevenDays = 7L * 24L * 60L * 60L * 1000L;
        return now + VALIDITY_BEFORE_MS >= notBefore.getTime()
                && now + sevenDays < notAfter.getTime();
    }

    static boolean verifySigningWorks(PrivateKey key, X509Certificate cert) {
        if (key == null || cert == null) return false;
        try {
            byte[] probe = "marco-remote-v1-probe".getBytes(StandardCharsets.UTF_8);
            Signature signer = Signature.getInstance("SHA256withECDSA");
            signer.initSign(key);
            signer.update(probe);
            byte[] sig = signer.sign();
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(cert.getPublicKey());
            verifier.update(probe);
            return verifier.verify(sig);
        } catch (Exception ignored) {
            return false;
        }
    }

    static void configureTls12Plus(SSLServerSocket serverSocket) {
        String[] supported = serverSocket.getSupportedProtocols();
        List<String> allowed = new ArrayList<>();
        for (String p : supported) {
            if ("TLSv1.3".equals(p) || "TLSv1.2".equals(p)) {
                allowed.add(p);
            }
        }
        if (allowed.isEmpty()) {
            throw new IllegalStateException("Neither TLSv1.3 nor TLSv1.2 supported");
        }
        serverSocket.setEnabledProtocols(allowed.toArray(new String[0]));
        serverSocket.setNeedClientAuth(false);
        serverSocket.setWantClientAuth(false);
    }

    static SSLContext buildServerSslContext(final PrivateKey privateKey, final X509Certificate cert)
            throws GeneralSecurityException {
        final X509Certificate[] chain = new X509Certificate[]{cert};
        X509ExtendedKeyManager km = new X509ExtendedKeyManager() {
            @Override public String[] getClientAliases(String keyType, Principal[] issuers) {
                return new String[0];
            }
            @Override public String chooseClientAlias(String[] keyType, Principal[] issuers, Socket socket) {
                return null;
            }
            @Override public String[] getServerAliases(String keyType, Principal[] issuers) {
                return matchesKeyType(keyType) ? new String[]{ALIAS} : new String[0];
            }
            @Override public String chooseServerAlias(String keyType, Principal[] issuers, Socket socket) {
                return matchesKeyType(keyType) ? ALIAS : null;
            }
            @Override public String chooseEngineServerAlias(String keyType, Principal[] issuers, SSLEngine engine) {
                return matchesKeyType(keyType) ? ALIAS : null;
            }
            @Override public X509Certificate[] getCertificateChain(String alias) {
                return ALIAS.equals(alias) ? chain.clone() : null;
            }
            @Override public PrivateKey getPrivateKey(String alias) {
                return ALIAS.equals(alias) ? privateKey : null;
            }
            private boolean matchesKeyType(String keyType) {
                if (keyType == null) return true;
                String alg = privateKey.getAlgorithm();
                if ("EC".equalsIgnoreCase(alg) || "ECDSA".equalsIgnoreCase(alg)) {
                    return keyType.equals("EC") || keyType.startsWith("EC_") || keyType.equals("ECDSA");
                }
                return keyType.equalsIgnoreCase(alg);
            }
        };
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(new KeyManager[]{km}, null, RNG);
        return ctx;
    }

    static KeyPair generateEcP256KeyPair() throws GeneralSecurityException {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"), RNG);
        return kpg.generateKeyPair();
    }

    /**
     * Generates a standards-compliant RFC 5280 X.509 v3 self-signed certificate signed with
     * ecdsa-with-SHA256, using zero third-party or sun.* internal classes.
     */
    static X509Certificate generateSelfSignedX509(KeyPair keyPair, String commonName)
            throws GeneralSecurityException {
        long now = System.currentTimeMillis();
        Date notBefore = new Date(now - VALIDITY_BEFORE_MS);
        Date notAfter = new Date(now + VALIDITY_AFTER_MS);
        byte[] serialBytes = new byte[16];
        RNG.nextBytes(serialBytes);
        serialBytes[0] &= 0x7F; // positive integer
        if (serialBytes[0] == 0) serialBytes[0] = 1;
        BigInteger serial = new BigInteger(1, serialBytes);

        // ecdsa-with-SHA256: 1.2.840.10045.4.3.2
        byte[] sigAlgId = derSeq(derOid(new int[]{1, 2, 840, 10045, 4, 3, 2}));
        // CN=<commonName>
        byte[] cnAttr = derSeq(
                derOid(new int[]{2, 5, 4, 3}),
                derUtf8String(commonName == null || commonName.isEmpty() ? "MarcoRemote" : commonName));
        byte[] name = derSeq(derSet(cnAttr));

        byte[] validity = derSeq(derTime(notBefore), derTime(notAfter));
        byte[] spki = keyPair.getPublic().getEncoded();

        // Extensions: BasicConstraints (CA:FALSE), KeyUsage (digitalSignature), EKU (serverAuth)
        byte[] extBasicConstraints = derSeq(
                derOid(new int[]{2, 5, 29, 19}),
                derBoolean(true),
                derOctetString(derSeq()));
        byte[] extKeyUsage = derSeq(
                derOid(new int[]{2, 5, 29, 15}),
                derBoolean(true),
                derOctetString(derBitString(new byte[]{(byte) 0x80}, 7)));
        byte[] extEku = derSeq(
                derOid(new int[]{2, 5, 29, 37}),
                derOctetString(derSeq(derOid(new int[]{1, 3, 6, 1, 5, 5, 7, 3, 1}))));
        byte[] extensions = derExplicit(3, derSeq(extBasicConstraints, extKeyUsage, extEku));

        byte[] tbs = derSeq(
                derExplicit(0, derInteger(BigInteger.valueOf(2))), // v3
                derInteger(serial),
                sigAlgId,
                name,
                validity,
                name,
                spki,
                extensions);

        Signature sig = Signature.getInstance("SHA256withECDSA");
        sig.initSign(keyPair.getPrivate(), RNG);
        sig.update(tbs);
        byte[] signatureBytes = sig.sign();

        byte[] certDer = derSeq(tbs, sigAlgId, derBitString(signatureBytes, 0));
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        return (X509Certificate) cf.generateCertificate(new ByteArrayInputStream(certDer));
    }

    // ---- Minimal ASN.1 DER encoder ----

    private static byte[] derSeq(byte[]... parts) {
        return derTag(0x30, concat(parts));
    }

    private static byte[] derSet(byte[]... parts) {
        return derTag(0x31, concat(parts));
    }

    private static byte[] derExplicit(int tagNo, byte[] inner) {
        return derTag(0xA0 | tagNo, inner);
    }

    private static byte[] derBoolean(boolean val) {
        return derTag(0x01, new byte[]{(byte) (val ? 0xFF : 0x00)});
    }

    private static byte[] derInteger(BigInteger value) {
        return derTag(0x02, value.toByteArray());
    }

    private static byte[] derBitString(byte[] bytes, int unusedBits) {
        byte[] content = new byte[bytes.length + 1];
        content[0] = (byte) unusedBits;
        System.arraycopy(bytes, 0, content, 1, bytes.length);
        return derTag(0x03, content);
    }

    private static byte[] derOctetString(byte[] bytes) {
        return derTag(0x04, bytes);
    }

    private static byte[] derUtf8String(String text) {
        return derTag(0x0C, text.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] derTime(Date date) {
        SimpleDateFormat yearFmt = new SimpleDateFormat("yyyy", Locale.US);
        yearFmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        int year = Integer.parseInt(yearFmt.format(date));
        if (year >= 1950 && year < 2050) {
            SimpleDateFormat fmt = new SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US);
            fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
            return derTag(0x17, fmt.format(date).getBytes(StandardCharsets.US_ASCII));
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return derTag(0x18, fmt.format(date).getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] derOid(int[] arcs) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(arcs[0] * 40 + arcs[1]);
        for (int i = 2; i < arcs.length; i++) {
            writeBase128(out, arcs[i]);
        }
        return derTag(0x06, out.toByteArray());
    }

    private static void writeBase128(ByteArrayOutputStream out, int val) {
        if (val < 128) {
            out.write(val);
            return;
        }
        byte[] tmp = new byte[5];
        int idx = 0;
        tmp[idx++] = (byte) (val & 0x7F);
        val >>>= 7;
        while (val > 0) {
            tmp[idx++] = (byte) ((val & 0x7F) | 0x80);
            val >>>= 7;
        }
        for (int i = idx - 1; i >= 0; i--) {
            out.write(tmp[i]);
        }
    }

    private static byte[] derTag(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        int len = content.length;
        if (len < 128) {
            out.write(len);
        } else {
            byte[] lenBytes = new byte[4];
            int count = 0;
            int rem = len;
            while (rem > 0) {
                lenBytes[count++] = (byte) (rem & 0xFF);
                rem >>>= 8;
            }
            out.write(0x80 | count);
            for (int i = count - 1; i >= 0; i--) {
                out.write(lenBytes[i]);
            }
        }
        out.write(content, 0, content.length);
        return out.toByteArray();
    }

    private static byte[] concat(byte[]... parts) {
        int total = 0;
        for (byte[] p : parts) total += p.length;
        byte[] out = new byte[total];
        int off = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, off, p.length);
            off += p.length;
        }
        return out;
    }
}
