// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Completed HTTP bodies and the private inbox live on the same app-data filesystem. */
final class PhoneInbox {
    static boolean validName(String name) {
        return name != null && !name.trim().isEmpty() && !name.startsWith(".")
                && name.getBytes(StandardCharsets.UTF_8).length <= 180
                && !name.matches("(?s).*[\\p{Cc}\\p{Cf}/\\\\].*");
    }

    static synchronized File save(File dir, String name, File body) throws IOException {
        if (!validName(name) || body == null || !body.isFile()) throw new IOException("Invalid file");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Inbox unavailable");
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0,dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        File target = new File(dir,name);
        for (int n = 2; target.exists(); n++) target = new File(dir,base+" ("+n+")"+extension);
        if (!body.renameTo(target)) throw new IOException("Could not save received file");
        return target;
    }
}
