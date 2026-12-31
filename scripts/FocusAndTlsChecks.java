// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import javax.net.ssl.X509TrustManager;

/** Host JVM checks for LegacyTlsCompat (Android 6-11 root CAs & TLS 1.2+) and TvFocusGuards math. */
public final class FocusAndTlsChecks {
    private static int passed;

    private static void check(String name, boolean condition) {
        if (!condition) throw new AssertionError("FAILED: " + name);
        System.out.println("PASS " + name);
        passed++;
    }

    public static void main(String[] args) throws Exception {
        // 1. Supplemental root CAs (ISRG Root X1 + HARICA TLS RSA Root CA 2021)
        List<X509Certificate> roots = LegacyTlsCompat.supplementalCertificates();
        check("two_supplemental_roots_loaded", roots.size() == 2);
        Date xmas2026 = new Date(1798176000000L);
        boolean foundIsrg = false;
        boolean foundHarica = false;
        for (X509Certificate cert : roots) {
            cert.checkValidity(xmas2026);
            String dn = cert.getSubjectX500Principal().getName();
            if (dn.contains("ISRG Root X1")) foundIsrg = true;
            if (dn.contains("HARICA TLS RSA Root CA 2021")) foundHarica = true;
        }
        check("isrg_and_harica_roots_valid_in_2026", foundIsrg && foundHarica);

        X509TrustManager tm = LegacyTlsCompat.compositeTrustManager();
        check("composite_trust_manager_merges_issuers", tm.getAcceptedIssuers().length >= 2);
        // Self-issued valid root anchor itself must validate cleanly via supplemental store
        tm.checkServerTrusted(new X509Certificate[]{roots.get(0)}, "RSA");
        tm.checkServerTrusted(new X509Certificate[]{roots.get(1)}, "RSA");
        check("supplemental_roots_accepted_by_composite_tm", true);

        boolean emptyRejected = false;
        try {
            tm.checkServerTrusted(new X509Certificate[0], "RSA");
        } catch (CertificateException | IllegalArgumentException expected) {
            emptyRejected = true;
        }
        check("invalid_empty_chain_still_rejected", emptyRejected);

        boolean nullEntryRejected = false;
        try {
            tm.checkServerTrusted(new X509Certificate[]{null}, "RSA");
        } catch (CertificateException expected) {
            nullEntryRejected = true;
        }
        check("null_certificate_entry_rejected_with_cert_exception", nullEntryRejected);

        // 1b. Android 7-15 RootTrustManager <domain-config> hostname-aware regression check
        final X509Certificate simulatedSystemCert = roots.get(0);
        final X509Certificate simulatedExtraOnlyCert = roots.get(1);
        javax.net.ssl.X509ExtendedTrustManager strictDomainRootTm = new javax.net.ssl.X509ExtendedTrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] c, String a) {}
            @Override public void checkClientTrusted(X509Certificate[] c, String a, java.net.Socket s) {}
            @Override public void checkClientTrusted(X509Certificate[] c, String a, javax.net.ssl.SSLEngine e) {}
            @Override public void checkServerTrusted(X509Certificate[] c, String a) throws CertificateException {
                throw new CertificateException(
                        "Domain specific configurations require that hostname aware checkServerTrusted(X509Certificate[], String, String) is used");
            }
            @Override public void checkServerTrusted(X509Certificate[] c, String a, java.net.Socket s) throws CertificateException {
                if (!c[0].equals(simulatedSystemCert)) throw new CertificateException("Untrusted by system");
            }
            @Override public void checkServerTrusted(X509Certificate[] c, String a, javax.net.ssl.SSLEngine e) throws CertificateException {
                if (!c[0].equals(simulatedSystemCert)) throw new CertificateException("Untrusted by system");
            }
            @SuppressWarnings("unused")
            public List<X509Certificate> checkServerTrusted(X509Certificate[] c, String a, String host) throws CertificateException {
                if (host == null || host.isEmpty()) throw new CertificateException("Missing host");
                if (!c[0].equals(simulatedSystemCert)) throw new CertificateException("Untrusted by system");
                return Arrays.asList(c);
            }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[]{simulatedSystemCert}; }
        };
        X509TrustManager singleExtraTm = new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] c, String a) {}
            @Override public void checkServerTrusted(X509Certificate[] c, String a) throws CertificateException {
                if (!c[0].equals(simulatedExtraOnlyCert)) throw new CertificateException("Untrusted by extra");
            }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[]{simulatedExtraOnlyCert}; }
        };
        X509TrustManager wrapped = LegacyTlsCompat.wrapCompositeTrustManagers(strictDomainRootTm, singleExtraTm);
        check("composite_is_extended_trust_manager", wrapped instanceof LegacyTlsCompat.Api24CompositeTrustManager);
        LegacyTlsCompat.Api24CompositeTrustManager extWrapped = (LegacyTlsCompat.Api24CompositeTrustManager) wrapped;
        extWrapped.checkServerTrusted(new X509Certificate[]{simulatedSystemCert}, "RSA", new java.net.Socket());
        extWrapped.checkServerTrusted(new X509Certificate[]{simulatedSystemCert}, "RSA", "api.github.com");
        extWrapped.checkServerTrusted(new X509Certificate[]{simulatedExtraOnlyCert}, "RSA", "api.met.no");
        check("android7_15_domain_config_hostname_aware_paths_pass", true);

        // 2. Legacy SSLSocket protocol upgrade (Android 6 API 23 Conscrypt simulation)
        List<String> upgraded = Arrays.asList(LegacyTlsCompat.selectModernProtocols(
                new String[]{"SSLv3", "TLSv1", "TLSv1.1", "TLSv1.2"},
                new String[]{"SSLv3", "TLSv1"}));
        check("protocol_upgrade_enables_tls12_and_strips_sslv3",
                upgraded.contains("TLSv1.2") && !upgraded.contains("SSLv3"));

        // 3. TvFocusGuards scale-clearance, edge-fade & vertical scroll clip bounds math
        int clearance48 = TvFocusGuards.requiredClearancePx(48, 1.05f, 2);
        check("focus_clearance_covers_half_scale_overhang_plus_stroke", clearance48 >= 6);
        check("edge_fade_zero_at_rest_top_or_bottom",
                TvFocusGuards.edgeFadeAlpha(0, 36) == 0f && TvFocusGuards.edgeFadeAlpha(4, 36) == 0f);
        check("edge_fade_ramps_smoothly",
                TvFocusGuards.edgeFadeAlpha(22, 36) > 0.4f && TvFocusGuards.edgeFadeAlpha(40, 36) == 1f);

        int bleed2x = TvFocusGuards.scrollHorizontalBleedPx(2.0f);
        check("scroll_horizontal_bleed_scales_with_density",
                bleed2x == 48 && TvFocusGuards.scrollHorizontalBleedPx(1.0f) == 24
                        && TvFocusGuards.scrollHorizontalBleedPx(0f) == 24
                        && TvFocusGuards.scrollHorizontalBleedPx(Float.NaN) == 24);
        int[] clip = new int[4];
        TvFocusGuards.computeVerticalScrollClipRect(0, 240, 992, 607, bleed2x, clip);
        check("vertical_scroll_clip_locks_y_and_preserves_horizontal_bleed",
                clip[0] == -48 && clip[1] == 240 && clip[2] == 1040 && clip[3] == 847);

        // Top/bottom focus magnification inside configured content padding stays within [scrollY, scrollY + height]
        int dialogItemClearance = TvFocusGuards.requiredClearancePx(136, 1.03f, 2); // 68dp @ 2x density
        check("dialog_content_padding_fits_top_and_bottom_focus_scale",
                16 + 4 >= dialogItemClearance); // body padding 8dp (16px) + row margin 2dp (4px)
        int folderTileClearance = TvFocusGuards.requiredClearancePx(230, 1.06f, 4); // 115dp @ 2x density
        check("folder_content_padding_fits_top_and_bottom_focus_scale",
                20 + 10 >= folderTileClearance); // grid padding 10dp (20px) + tile margin 5dp (10px)

        System.out.println("OK " + passed + " focus/TLS checks");
    }
}
