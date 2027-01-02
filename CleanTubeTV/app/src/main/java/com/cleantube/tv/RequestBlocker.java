package com.cleantube.tv;

import android.net.Uri;
import java.util.Locale;

/**
 * Fast URL filter for YouTube ad, tracking, and Shorts endpoints.
 */
public final class RequestBlocker {

    private static final String[] BLOCKED_HOST_SUFFIXES = {
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "adservice.google.com",
        "adservice.google.co.in",
        "imasdk.googleapis.com",
        "2mdn.net",
        "moatads.com",
        "pagead.l.doubleclick.net",
        "static.doubleclick.net",
        "googleads.g.doubleclick.net",
        "pubads.g.doubleclick.net",
        "securepubads.g.doubleclick.net",
        "tpc.googlesyndication.com",
        "pagead2.googlesyndication.com",
        "ade.googlesyndication.com",
        "s0.2mdn.net"
    };

    private static final String[] BLOCKED_PATH_SUBSTRINGS = {
        "/pagead/",
        "/api/stats/ads",
        "/api/stats/atr",
        "/ptracking",
        "/pcs/activeview",
        "/youtubei/v1/player/ad_break",
        "/youtubei/v1/reel/reel_watch_sequence",
        "/youtubei/v1/reel/reel_item_watch",
        "/youtubei/v1/reel",
        "browseid=feshorts",
        "/get_midroll_info",
        "/generate_204?ad",
        "/shorts/"
    };

    private static final String[] ALLOWED_NAV_HOST_SUFFIXES = {
        "youtube.com",
        "youtu.be",
        "youtube-nocookie.com",
        "accounts.google.com",
        "accounts.youtube.com",
        "myaccount.google.com",
        "consent.google.com",
        "consent.youtube.com",
        "gstatic.com",
        "googleapis.com",
        "googleusercontent.com"
    };

    private RequestBlocker() {}

    public static boolean isBlockedRequest(Uri uri) {
        if (uri == null) return false;
        String host = uri.getHost();
        if (host == null) return false;
        host = host.toLowerCase(Locale.US);

        for (String suffix : BLOCKED_HOST_SUFFIXES) {
            if (host.equals(suffix) || host.endsWith("." + suffix)) {
                return true;
            }
        }

        String path = uri.getEncodedPath();
        String pathLower = path != null ? path.toLowerCase(Locale.US) : "";
        String fullLower = uri.toString().toLowerCase(Locale.US);

        for (String sub : BLOCKED_PATH_SUBSTRINGS) {
            if (pathLower.contains(sub) || fullLower.contains(sub)) {
                return true;
            }
        }

        // Exact /shorts path or Shorts browse hash
        if (pathLower.equals("/shorts")) {
            return true;
        }
        String fragment = uri.getEncodedFragment();
        if (fragment != null) {
            String fragLower = fragment.toLowerCase(Locale.US);
            if (fragLower.contains("/shorts") || fragLower.contains("feshorts")) {
                return true;
            }
        }

        // Block known ad video playback segments on googlevideo.com
        if (host.endsWith("googlevideo.com")) {
            String query = uri.getEncodedQuery();
            if (query != null) {
                String q = query.toLowerCase(Locale.US);
                if (q.contains("ctier=l") || q.contains("oad=") || q.contains("adformat=")) {
                    return true;
                }
            }
        }

        // Block /log_event ads telemetry? Keep normal player heartbeats so login/history work.
        if (host.endsWith("youtube.com") && pathLower.equals("/error_204")) {
            String q = uri.getEncodedQuery();
            if (q != null && q.toLowerCase(Locale.US).contains("ad")) {
                return true;
            }
        }

        return false;
    }

    public static boolean isShortsUrl(Uri uri) {
        if (uri == null) return false;
        String lower = uri.toString().toLowerCase(Locale.US);
        return lower.contains("/shorts/")
            || lower.endsWith("/shorts")
            || lower.contains("browseid=feshorts")
            || lower.contains("feshorts");
    }

    public static boolean isAllowedNavigationHost(Uri uri) {
        if (uri == null) return false;
        String scheme = uri.getScheme();
        if (scheme == null || !scheme.equalsIgnoreCase("https")) {
            return false;
        }
        String host = uri.getHost();
        if (host == null) return false;
        host = host.toLowerCase(Locale.US);
        for (String suffix : ALLOWED_NAV_HOST_SUFFIXES) {
            if (host.equals(suffix) || host.endsWith("." + suffix)) {
                return true;
            }
        }
        return false;
    }
}
