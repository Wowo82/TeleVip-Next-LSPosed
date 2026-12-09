package com.magiii.televipnext.updater;

import com.magiii.televipnext.BuildConfig;

/**
 * Pure Java formatting helpers that clearly distinguish local/modified DEV builds
 * from clean tagged GitHub Releases across Settings, Credits, Updater, and Diagnostics.
 */
public final class BuildIdentity {

    private BuildIdentity() {}

    public static boolean isDevBuild() {
        return BuildConfig.IS_DEV_BUILD;
    }

    /**
     * Exact version of the module currently loaded in memory (e.g. {@code "v1.5.1 (21)"}).
     */
    public static String getLoadedVersionWithCode() {
        return formatTag(BuildConfig.VERSION_NAME) + " (" + BuildConfig.VERSION_CODE + ")";
    }

    /**
     * Compact pill label for DEV builds (e.g. {@code "DEV · 4dcb8aa"} or {@code "DEV · 4dcb8aa*"}),
     * or empty string for clean tagged releases.
     */
    public static String getDevBadgeLabel() {
        return formatDevBadgeLabel(
                BuildConfig.IS_DEV_BUILD,
                BuildConfig.GIT_COMMIT,
                BuildConfig.GIT_DIRTY);
    }

    /**
     * Very short pill for tight top headers: {@code "DEV"} on dev builds, empty on releases.
     */
    public static String getHeaderDevBadgeLabel() {
        return BuildConfig.IS_DEV_BUILD ? "DEV" : "";
    }

    /**
     * Human-facing version tag for Update rows & banners
     * (e.g. {@code "v1.5.1"} on release, {@code "v1.5.1-dev (4dcb8aa)"} on dev).
     */
    public static String getDisplayVersionTag() {
        return formatDisplayVersionTag(
                BuildConfig.VERSION_NAME,
                BuildConfig.IS_DEV_BUILD,
                BuildConfig.GIT_COMMIT,
                BuildConfig.GIT_DIRTY);
    }

    /**
     * Detailed version string for Credits Hero / Diagnostic reports
     * (e.g. {@code "v1.5.1 (21)"} on release, {@code "v1.5.1-dev (21 · +9 · 4dcb8aa)"} on dev).
     */
    public static String getDiagnosticVersion() {
        return formatDiagnosticVersion(
                BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE,
                BuildConfig.IS_DEV_BUILD,
                BuildConfig.GIT_COMMIT,
                BuildConfig.GIT_COMMITS_AHEAD,
                BuildConfig.GIT_DIRTY);
    }

    public static String formatDevBadgeLabel(boolean isDev, String gitCommit, boolean dirty) {
        if (!isDev) return "";
        String commit = sanitizeCommit(gitCommit);
        if (commit.isEmpty()) {
            return dirty ? "DEV*" : "DEV";
        }
        return "DEV \u00b7 " + commit + (dirty ? "*" : "");
    }

    public static String formatDisplayVersionTag(
            String versionName, boolean isDev, String gitCommit, boolean dirty) {
        String base = formatTag(versionName);
        if (!isDev) return base;
        String commit = sanitizeCommit(gitCommit);
        if (commit.isEmpty()) {
            return base + "-dev" + (dirty ? "*" : "");
        }
        return base + "-dev (" + commit + (dirty ? "*" : "") + ")";
    }

    public static String formatDiagnosticVersion(
            String versionName,
            long versionCode,
            boolean isDev,
            String gitCommit,
            int commitsAhead,
            boolean dirty) {
        String base = formatTag(versionName);
        if (!isDev) {
            return base + " (" + versionCode + ")";
        }
        StringBuilder meta = new StringBuilder();
        meta.append(versionCode);
        if (commitsAhead > 0) {
            meta.append(" \u00b7 +").append(commitsAhead);
        }
        String commit = sanitizeCommit(gitCommit);
        if (!commit.isEmpty()) {
            meta.append(" \u00b7 ").append(commit);
        }
        if (dirty) {
            meta.append("*");
        }
        return base + "-dev (" + meta + ")";
    }

    public static String formatTag(String rawVersion) {
        if (rawVersion == null) return "";
        String s = rawVersion.trim();
        if (s.isEmpty()) return "";
        return (s.startsWith("v") || s.startsWith("V")) ? s : ("v" + s);
    }

    private static String sanitizeCommit(String commit) {
        if (commit == null) return "";
        String c = commit.trim();
        return c.length() > 10 ? c.substring(0, 10) : c;
    }
}
