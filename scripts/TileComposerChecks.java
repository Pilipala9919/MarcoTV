// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.graphics.Bitmap;
import java.io.File;
import java.util.Arrays;

/**
 * Pure Java offline checks for V2 automatic tile palette extraction, contrast selection,
 * backup allowlist sync, and ArtworkCache disk-layer backup isolation.
 */
public final class TileComposerChecks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        passed++;
        System.out.println("PASS " + name);
    }

    private static int[] solid(int size, int argb) {
        int[] px = new int[size * size];
        Arrays.fill(px, argb);
        return px;
    }

    private static boolean closeColor(int a, int b, int tolerance) {
        int dr = Math.abs(((a >>> 16) & 0xFF) - ((b >>> 16) & 0xFF));
        int dg = Math.abs(((a >>> 8) & 0xFF) - ((b >>> 8) & 0xFF));
        int db = Math.abs((a & 0xFF) - (b & 0xFF));
        return ((a >>> 24) & 0xFF) == 255 && dr <= tolerance && dg <= tolerance && db <= tolerance;
    }

    private static void deleteTree(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] children = dir.listFiles();
        if (children != null) for (File c : children) deleteTree(c);
        dir.delete();
    }

    public static void main(String[] args) {
        // 1. Pure white icon -> skipped as near-white -> clean fallback
        int whiteDom = TilePalette.extractDominantColor(solid(24, 0xFFFFFFFF), 24, 24);
        check("pure_white_icon_falls_back_cleanly", whiteDom == TilePalette.FALLBACK_DOMINANT);

        // 2. Pure transparent and low-alpha icons -> skipped -> clean fallback
        int transDom = TilePalette.extractDominantColor(solid(24, 0x00000000), 24, 24);
        int lowAlphaDom = TilePalette.extractDominantColor(solid(24, 0x55FF3300), 24, 24);
        check("transparent_icon_falls_back_cleanly",
                transDom == TilePalette.FALLBACK_DOMINANT && lowAlphaDom == TilePalette.FALLBACK_DOMINANT);

        // 3. Pure black icon -> skipped as near-black -> clean fallback
        int blackDom = TilePalette.extractDominantColor(solid(24, 0xFF000000), 24, 24);
        check("pure_black_icon_falls_back_cleanly", blackDom == TilePalette.FALLBACK_DOMINANT);

        // 4. Monochrome red / blue / green icons (24x24 and 96x96 downsampled)
        int red = TilePalette.extractDominantColor(solid(24, 0xFFE53935), 24, 24);
        int blue = TilePalette.extractDominantColor(solid(96, 0xFF1E88E5), 96, 96);
        int green = TilePalette.extractDominantColor(solid(48, 0xFF43A047), 48, 48);
        check("monochrome_brand_icons_extract_exact_color",
                closeColor(red, 0xFFE53935, 2)
                        && closeColor(blue, 0xFF1E88E5, 2)
                        && closeColor(green, 0xFF43A047, 2));

        // 5. Monochrome neutral mid-gray icon preserves gray tone
        int gray = TilePalette.extractDominantColor(solid(24, 0xFF707880), 24, 24);
        check("monochrome_gray_icon_preserves_mid_gray", closeColor(gray, 0xFF707880, 2));

        // 6. Mostly white background with 25% vivid purple emblem skips white and picks purple
        int[] whiteWithPurple = solid(24, 0xFFFFFFFF);
        for (int y = 6; y < 18; y++) {
            for (int x = 6; x < 18; x++) {
                whiteWithPurple[y * 24 + x] = 0xFF7C4DFF;
            }
        }
        int purpleDom = TilePalette.extractDominantColor(whiteWithPurple, 24, 24);
        check("white_backdrop_with_vivid_logo_extracts_logo_color", closeColor(purpleDom, 0xFF7C4DFF, 3));

        // 7. HSL saturation-weighted mode prefers vivid accent over larger muted gray-blue area
        int[] mixed = solid(24, 0xFF56606B); // ~60% muted low-saturation slate
        int vividOrange = 0xFFFF6D00;
        for (int y = 0; y < 24; y++) {
            for (int x = 0; x < 10; x++) {
                mixed[y * 24 + x] = vividOrange; // ~41% vivid orange
            }
        }
        int mixedDom = TilePalette.extractDominantColor(mixed, 24, 24);
        check("saturation_weighted_mode_prefers_vivid_brand_color", closeColor(mixedDom, vividOrange, 4));

        // 8. Vertical gradient shifts lightness +8% top and -10% bottom
        int midTeal = TilePalette.hslToArgb(190f, 0.72f, 0.50f);
        int[] grad = TilePalette.gradientColors(midTeal);
        float[] baseHsl = new float[3], topHsl = new float[3], bottomHsl = new float[3];
        TilePalette.rgbToHsl(midTeal, baseHsl);
        TilePalette.rgbToHsl(grad[0], topHsl);
        TilePalette.rgbToHsl(grad[1], bottomHsl);
        check("vertical_gradient_applies_plus8_top_and_minus10_bottom_lightness",
                Math.abs((topHsl[2] - baseHsl[2]) - 0.08f) < 0.015f
                        && Math.abs((baseHsl[2] - bottomHsl[2]) - 0.10f) < 0.015f
                        && Math.abs(topHsl[0] - baseHsl[0]) < 2.5f
                        && Math.abs(bottomHsl[0] - baseHsl[0]) < 2.5f);

        // 9. Contrast ink selection picks white on dark and dark ink on bright backgrounds
        int[] darkBlueGrad = TilePalette.gradientColors(0xFF153B6E);
        int[] brightYellowGrad = TilePalette.gradientColors(0xFFFFEB3B);
        int[] brightMintGrad = TilePalette.gradientColors(0xFF98F5D0);
        int darkInkChoice = TilePalette.selectTextColor(darkBlueGrad[0], darkBlueGrad[1]);
        int yellowInkChoice = TilePalette.selectTextColor(brightYellowGrad[0], brightYellowGrad[1]);
        int mintInkChoice = TilePalette.selectTextColor(brightMintGrad[0], brightMintGrad[1]);
        int fallbackInkChoice = TilePalette.selectTextColor(TilePalette.FALLBACK_DOMINANT);
        check("contrast_selection_chooses_legible_ink_for_dark_and_bright_tiles",
                darkInkChoice == TilePalette.LIGHT_INK
                        && fallbackInkChoice == TilePalette.LIGHT_INK
                        && yellowInkChoice == TilePalette.DARK_INK
                        && mintInkChoice == TilePalette.DARK_INK
                        && TilePalette.contrastRatio(darkBlueGrad[0], darkInkChoice) >= 4.5f
                        && TilePalette.contrastRatio(brightYellowGrad[1], yellowInkChoice) >= 4.5f);

        // 9b. Seamless edge backdrop detection: white-boxed icon (小爱同学 pattern) extends crisp white card + dark ink
        int[] xiaoaiIcon = solid(48, 0x00000000);
        for (int y = 4; y < 44; y++) {
            for (int x = 4; x < 44; x++) {
                xiaoaiIcon[y * 48 + x] = 0xFFFFFFFF;
            }
        }
        for (int y = 14; y < 34; y++) {
            for (int x = 14; x < 34; x++) {
                xiaoaiIcon[y * 48 + x] = 0xFF00BCD4; // vivid cyan center emblem
            }
        }
        int xiaoaiEdge = TilePalette.extractEdgeBackdropColor(xiaoaiIcon, 48, 48);
        int[] xiaoaiGrad = TilePalette.seamlessGradientColors(xiaoaiEdge);
        check("white_boxed_icon_extends_seamless_white_backdrop_with_dark_ink",
                closeColor(xiaoaiEdge, 0xFFFFFFFF, 2)
                        && closeColor(xiaoaiGrad[1], 0xFFFFFFFF, 2)
                        && TilePalette.selectTextColor(xiaoaiGrad[0], xiaoaiGrad[2]) == TilePalette.DARK_INK);

        // 9c. Solid colored rounded-square plate (电视管家 green) extends matching green backdrop
        int[] greenPlate = solid(48, 0x00000000);
        for (int y = 3; y < 45; y++) {
            for (int x = 3; x < 45; x++) {
                boolean corner = (x < 7 || x > 40) && (y < 7 || y > 40);
                if (!corner) greenPlate[y * 48 + x] = 0xFF22B854;
            }
        }
        for (int y = 16; y < 32; y++) {
            for (int x = 16; x < 32; x++) {
                greenPlate[y * 48 + x] = 0xFFFFFFFF;
            }
        }
        int greenEdge = TilePalette.extractEdgeBackdropColor(greenPlate, 48, 48);
        check("colored_rounded_square_plate_extends_matching_color", closeColor(greenEdge, 0xFF22B854, 3));

        // 9d. Free-floating transparent glyph (non-square) and noisy multi-color border fall back to 0
        int[] floatingCircle = solid(48, 0x00000000);
        for (int y = 0; y < 48; y++) {
            for (int x = 0; x < 48; x++) {
                int dx = x - 24, dy = y - 24;
                if (dx * dx + dy * dy <= 16 * 16) floatingCircle[y * 48 + x] = 0xFF5E5CE6;
            }
        }
        int[] noisyBorder = new int[48 * 48];
        for (int y = 0; y < 48; y++) {
            for (int x = 0; x < 48; x++) {
                noisyBorder[y * 48 + x] = ((x + y) % 3 == 0) ? 0xFFFF0000 : (((x + y) % 3 == 1) ? 0xFF00FF00 : 0xFF0000FF);
            }
        }
        check("floating_and_noisy_icons_return_zero_edge_backdrop",
                TilePalette.extractEdgeBackdropColor(floatingCircle, 48, 48) == 0
                        && TilePalette.extractEdgeBackdropColor(noisyBorder, 48, 48) == 0);

        // 10. auto_compose_tiles persisted setting synced to BackupStore allowlist
        check("auto_compose_tiles_is_in_backup_allowlist_as_boolean",
                SettingsCatalog.allowed("home", "auto_compose_tiles")
                        && "b".equals(SettingsCatalog.expectedType("home", "auto_compose_tiles")));

        // 11. ArtworkCache disk layer filenames are never included in BackupStore image allowlist
        String keyOne = "pkg:com.demo.one:composed:v1:rich:1000:Demo One";
        String keyTwo = "pkg:com.demo.two:composed:v1:rich:2000:Demo Two";
        String fnOne = ArtworkCache.diskFileName("com.demo.one", keyOne);
        String fnTwo = ArtworkCache.diskFileName("com.demo.two", keyTwo);
        check("composed_disk_filenames_excluded_from_backup_images",
                fnOne.startsWith("tile-") && fnOne.endsWith(".png")
                        && !fnOne.equals(fnTwo)
                        && !SettingsCatalog.imageName(fnOne)
                        && !SettingsCatalog.imageName(fnTwo)
                        && !SettingsCatalog.imageName(ArtworkCache.COMPOSED_DISK_FOLDER));

        // 12. Disk cache round-trip, package-scoped invalidation, and clear/regenerate isolation
        File tempRoot = new File(System.getProperty("java.io.tmpdir"), "marcotv-tile-cache-test-" + System.nanoTime());
        File filesDir = new File(tempRoot, "files");
        File cacheDir = new File(tempRoot, "cache/" + ArtworkCache.COMPOSED_DISK_FOLDER);
        filesDir.mkdirs();
        try {
            ArtworkCache.configureDiskDir(cacheDir);
            Bitmap bmp1 = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888);
            Bitmap bmp2 = Bitmap.createBitmap(512, 288, Bitmap.Config.ARGB_8888);
            ArtworkCache.put(keyOne, bmp1);
            ArtworkCache.putDisk("com.demo.one", keyOne, bmp1);
            ArtworkCache.putDisk("com.demo.two", keyTwo, bmp2);

            Bitmap readOne = ArtworkCache.getDisk("com.demo.one", keyOne);
            Bitmap readTwo = ArtworkCache.getDisk("com.demo.two", keyTwo);
            File[] filesInBackupDir = filesDir.listFiles();
            check("disk_cache_roundtrip_lives_outside_backup_files_dir",
                    readOne != null && readOne.getWidth() == 640 && readOne.getHeight() == 360
                            && readTwo != null && readTwo.getWidth() == 512 && readTwo.getHeight() == 288
                            && (filesInBackupDir == null || filesInBackupDir.length == 0));

            ArtworkCache.invalidatePackage("com.demo.one");
            check("invalidate_package_evicts_only_target_memory_and_disk",
                    ArtworkCache.get(keyOne) == null
                            && ArtworkCache.getDisk("com.demo.one", keyOne) == null
                            && ArtworkCache.getDisk("com.demo.two", keyTwo) != null);

            ArtworkCache.clearDisk();
            check("clear_disk_allows_clean_regeneration",
                    ArtworkCache.getDisk("com.demo.two", keyTwo) == null);
        } finally {
            ArtworkCache.configureDiskDir(null);
            deleteTree(tempRoot);
        }

        // 13. Wide-banner aspect filter & sharp multi-color box rounding detection (sideloaded anime APKs)
        check("wide_banner_aspect_rejects_square_fake_banners",
                TilePalette.isWideBannerAspect(320, 180)
                        && TilePalette.isWideBannerAspect(640, 360)
                        && !TilePalette.isWideBannerAspect(192, 192)
                        && !TilePalette.isWideBannerAspect(180, 240));
        int[] sharpAnimeSquare = new int[48 * 48];
        for (int y = 0; y < 48; y++) {
            for (int x = 0; x < 48; x++) {
                // Multi-colored illustration (blue sky top, pink hair mid, dark outfit bottom) -> 0 edge backdrop, sharp corners
                sharpAnimeSquare[y * 48 + x] = y < 16 ? 0xFF4DA6FF : (y < 32 ? 0xFFFF7AA8 : 0xFF1F2436);
            }
        }
        int[] floatingDisc = new int[48 * 48];
        for (int y = 0; y < 48; y++) {
            for (int x = 0; x < 48; x++) {
                int dx = x - 24, dy = y - 24;
                if (dx * dx + dy * dy <= 20 * 20) floatingDisc[y * 48 + x] = 0xFFFF5C8A;
            }
        }
        check("sharp_multicolor_square_icon_triggers_rounded_box_mask",
                TilePalette.extractEdgeBackdropColor(sharpAnimeSquare, 48, 48) == 0
                        && TilePalette.shouldRoundBoxIcon(sharpAnimeSquare, 48, 48)
                        && !TilePalette.shouldRoundBoxIcon(floatingDisc, 48, 48));

        System.out.println("OK " + passed + " tile composer checks");
    }
}
