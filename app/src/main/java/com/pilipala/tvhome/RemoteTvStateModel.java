// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure JVM deterministic domain model for MarcoTV Protocol v1.0 semantics:
 * bounded card grid navigation, boundary no_change, double-revision card activation,
 * shelf group switching, blocked surface enforcement, and capability rejection.
 */
final class RemoteTvStateModel {
    private String surface = "cards";
    private int focusRevision = 1;
    private int layoutRevision = 1;
    private int stateRevision = 1;

    private final List<String> groups = new ArrayList<>();
    private int groupIndex = 0;
    private final List<List<String>> grid = new ArrayList<>();
    private int row = 0;
    private int col = 0;
    private String lastActivatedId;

    RemoteTvStateModel() {
        groups.add("default");
    }

    RemoteTvStateModel(
            String surface,
            int focusRevision,
            int layoutRevision,
            int stateRevision,
            List<String> groups,
            int groupIndex,
            List<List<String>> grid,
            int row,
            int col) {
        this.surface = RemoteProtocolV1Codec.VALID_SURFACES.contains(surface) ? surface : "cards";
        this.focusRevision = Math.max(1, focusRevision);
        this.layoutRevision = Math.max(1, layoutRevision);
        this.stateRevision = Math.max(1, stateRevision);
        this.groups.clear();
        if (groups != null && !groups.isEmpty()) {
            this.groups.addAll(groups);
        } else {
            this.groups.add("default");
        }
        this.groupIndex = Math.max(0, Math.min(groupIndex, this.groups.size() - 1));
        this.grid.clear();
        if (grid != null) {
            for (List<String> r : grid) {
                this.grid.add(new ArrayList<>(r));
            }
        }
        this.row = this.grid.isEmpty() ? 0 : Math.max(0, Math.min(row, this.grid.size() - 1));
        int cols = this.grid.isEmpty() ? 0 : this.grid.get(this.row).size();
        this.col = cols == 0 ? 0 : Math.max(0, Math.min(col, cols - 1));
    }

    String surface() { return surface; }
    int focusRevision() { return focusRevision; }
    int layoutRevision() { return layoutRevision; }
    int stateRevision() { return stateRevision; }
    int row() { return row; }
    int col() { return col; }
    int groupIndex() { return groupIndex; }
    String lastActivatedId() { return lastActivatedId; }

    void setSurface(String nextSurface) {
        if (!RemoteProtocolV1Codec.VALID_SURFACES.contains(nextSurface)) {
            throw new IllegalArgumentException("invalid surface: " + nextSurface);
        }
        if (!nextSurface.equals(this.surface)) {
            this.surface = nextSurface;
            this.stateRevision++;
        }
    }

    void forceSurfaceEvent(String nextSurface) {
        if (!RemoteProtocolV1Codec.VALID_SURFACES.contains(nextSurface)) {
            throw new IllegalArgumentException("invalid surface: " + nextSurface);
        }
        this.surface = nextSurface;
        this.stateRevision++;
    }

    void onLocalFocusMove() {
        this.focusRevision++;
        this.stateRevision++;
    }

    void onLayoutChange() {
        this.layoutRevision++;
        this.focusRevision++;
        this.stateRevision++;
    }

    void syncSnapshot(
            String nextSurface,
            List<String> groupLabels,
            int activeGroupIdx,
            List<List<String>> rowsGrid,
            int activeRow,
            int activeCol,
            boolean bumpFocus,
            boolean bumpLayout) {
        boolean surfaceChanged = !this.surface.equals(nextSurface);
        this.surface = nextSurface;
        this.groups.clear();
        if (groupLabels != null && !groupLabels.isEmpty()) {
            this.groups.addAll(groupLabels);
        } else {
            this.groups.add("default");
        }
        this.groupIndex = Math.max(0, Math.min(activeGroupIdx, this.groups.size() - 1));
        this.grid.clear();
        if (rowsGrid != null) {
            for (List<String> r : rowsGrid) {
                this.grid.add(new ArrayList<>(r));
            }
        }
        this.row = this.grid.isEmpty() ? 0 : Math.max(0, Math.min(activeRow, this.grid.size() - 1));
        int cols = this.grid.isEmpty() ? 0 : this.grid.get(this.row).size();
        this.col = cols == 0 ? 0 : Math.max(0, Math.min(activeCol, cols - 1));
        if (bumpLayout) this.layoutRevision++;
        if (bumpFocus || bumpLayout) this.focusRevision++;
        if (bumpFocus || bumpLayout || surfaceChanged) this.stateRevision++;
    }

    Map<String, Object> capabilities() {
        Map<String, Object> caps = new LinkedHashMap<>();
        if ("blocked".equals(surface)) {
            caps.put("nav", Collections.emptyList());
            caps.put("textCommit", Boolean.FALSE);
            caps.put("tvCards", Boolean.FALSE);
            caps.put("mediaControl", Collections.emptyList());
            return caps;
        }
        caps.put("nav", Arrays.asList("up", "down", "left", "right", "confirm", "back", "home", "menu"));
        caps.put("textCommit", Boolean.FALSE);
        caps.put("tvCards", Boolean.valueOf("cards".equals(surface)));
        caps.put("mediaControl", Collections.emptyList());
        return caps;
    }

    Map<String, Object> tvStateSnapshot() {
        List<String> rowItems = (row >= 0 && row < grid.size()) ? grid.get(row) : Collections.<String>emptyList();
        String selected = (col >= 0 && col < rowItems.size()) ? rowItems.get(col) : "";
        String groupId = (groupIndex >= 0 && groupIndex < groups.size()) ? groups.get(groupIndex) : "default";
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("groupId", groupId);
        snap.put("row", row);
        snap.put("col", col);
        snap.put("rows", grid.size());
        snap.put("colsInRow", rowItems.size());
        snap.put("selectedOpaqueId", selected);
        return snap;
    }

    Map<String, Object> statePayload() {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("surface", surface);
        state.put("focusRevision", focusRevision);
        state.put("layoutRevision", layoutRevision);
        state.put("stateRevision", stateRevision);
        state.put("capabilities", capabilities());
        state.put("inputPrompt", null);
        state.put("tvState", tvStateSnapshot());
        state.put("mediaState", null);
        return state;
    }

    private RemoteSessionServer.CommandResult res(String result, String errorCode, Map<String, Object> data) {
        return new RemoteSessionServer.CommandResult(
                result, errorCode, focusRevision, layoutRevision, stateRevision, data);
    }

    RemoteSessionServer.CommandResult execute(String cmdType, Map<String, Object> payload) {
        if (payload == null) {
            return res("rejected", "invalid_payload", null);
        }

        if ("tv.focus.snapshot".equals(cmdType)) {
            if ("blocked".equals(surface)) {
                return res("rejected", "unsupported_surface", null);
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("tvState", tvStateSnapshot());
            return res("applied", null, data);
        }

        if ("media.snapshot".equals(cmdType)
                || "media.command".equals(cmdType)
                || "media.selectEpisode".equals(cmdType)
                || "media.switchChannel".equals(cmdType)
                || "media.searchCommit".equals(cmdType)) {
            return res("rejected", "unsupported_capability", null);
        }

        if ("blocked".equals(surface)) {
            return res("rejected", "unsupported_surface", null);
        }

        if ("nav.step".equals(cmdType)) {
            String dir = RemoteProtocolV1Codec.asString(payload, "dir");
            if (!RemoteProtocolV1Codec.VALID_DIRS.contains(dir)) {
                return res("rejected", "invalid_payload", null);
            }
            if (payload.containsKey("expectedFocusRevision")) {
                Integer exp = RemoteProtocolV1Codec.asExactInt(payload, "expectedFocusRevision");
                if (exp == null) {
                    return res("rejected", "invalid_payload", null);
                }
                if (exp != focusRevision) {
                    return res("rejected", "stale_focus", "cards".equals(surface) ? tvStateSnapshot() : null);
                }
            }
            if (!"cards".equals(surface)) {
                focusRevision++;
                stateRevision++;
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("dir", dir);
                return res("applied", null, data);
            }
            return stepGrid(dir);
        }

        if ("nav.action".equals(cmdType)) {
            String action = RemoteProtocolV1Codec.asString(payload, "action");
            if (!RemoteProtocolV1Codec.VALID_ACTIONS.contains(action)) {
                return res("rejected", "invalid_payload", null);
            }
            stateRevision++;
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("action", action);
            return res("applied", null, data);
        }

        if ("text.commit".equals(cmdType)) {
            return res("rejected", "unsupported_surface", null);
        }

        if ("tv.card.activate".equals(cmdType)) {
            if (!"cards".equals(surface)) {
                return res("rejected", "unsupported_surface", null);
            }
            Integer expF = RemoteProtocolV1Codec.asExactInt(payload, "expectedFocusRevision");
            Integer expL = RemoteProtocolV1Codec.asExactInt(payload, "expectedLayoutRevision");
            if (expF == null || expL == null) {
                return res("rejected", "invalid_payload", null);
            }
            if (expF != focusRevision) {
                return res("rejected", "stale_focus", tvStateSnapshot());
            }
            if (expL != layoutRevision) {
                return res("rejected", "stale_state", tvStateSnapshot());
            }
            Map<String, Object> snap = tvStateSnapshot();
            String selected = (String) snap.get("selectedOpaqueId");
            if (selected == null || selected.isEmpty()) {
                return res("no_change", null, snap);
            }
            lastActivatedId = selected;
            stateRevision++;
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("activatedOpaqueId", selected);
            return res("applied", null, data);
        }

        if ("tv.group.switch".equals(cmdType)) {
            if (!"cards".equals(surface)) {
                return res("rejected", "unsupported_surface", null);
            }
            boolean hasGroup = payload.containsKey("groupId");
            boolean hasDelta = payload.containsKey("delta");
            if (hasGroup == hasDelta) {
                return res("rejected", "invalid_payload", null);
            }
            int newIdx;
            if (hasGroup) {
                String gid = RemoteProtocolV1Codec.asString(payload, "groupId");
                if (gid == null || !groups.contains(gid)) {
                    return res("rejected", "invalid_payload", null);
                }
                newIdx = groups.indexOf(gid);
            } else {
                Integer delta = RemoteProtocolV1Codec.asExactInt(payload, "delta");
                if (delta == null || (delta != -1 && delta != 1)) {
                    return res("rejected", "invalid_payload", null);
                }
                newIdx = groups.isEmpty() ? 0 : ((groupIndex + delta) % groups.size() + groups.size()) % groups.size();
            }
            if (newIdx == groupIndex) {
                Map<String, Object> data = tvStateSnapshot();
                return res("no_change", null, data);
            }
            groupIndex = newIdx;
            row = 0;
            col = 0;
            layoutRevision++;
            focusRevision++;
            stateRevision++;
            Map<String, Object> data = tvStateSnapshot();
            return res("applied", null, data);
        }

        return res("rejected", "invalid_payload", null);
    }

    private RemoteSessionServer.CommandResult stepGrid(String dir) {
        if (grid.isEmpty()) {
            return res("no_change", null, tvStateSnapshot());
        }
        int newRow = row;
        int newCol = col;
        if ("left".equals(dir)) {
            if (newCol > 0) newCol--;
        } else if ("right".equals(dir)) {
            if (newCol + 1 < grid.get(newRow).size()) newCol++;
        } else if ("up".equals(dir)) {
            if (newRow > 0) {
                newRow--;
                int cols = grid.get(newRow).size();
                newCol = cols == 0 ? 0 : Math.min(newCol, cols - 1);
            }
        } else if ("down".equals(dir)) {
            if (newRow + 1 < grid.size()) {
                newRow++;
                int cols = grid.get(newRow).size();
                newCol = cols == 0 ? 0 : Math.min(newCol, cols - 1);
            }
        }
        if (newRow == row && newCol == col) {
            return res("no_change", null, tvStateSnapshot());
        }
        row = newRow;
        col = newCol;
        focusRevision++;
        stateRevision++;
        return res("applied", null, tvStateSnapshot());
    }
}
