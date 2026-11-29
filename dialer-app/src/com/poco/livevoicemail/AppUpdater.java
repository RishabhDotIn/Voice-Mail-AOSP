package com.poco.livevoicemail;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.SocketException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

public final class AppUpdater {
    public static final String REPO_URL = "https://github.com/RishabhDotIn/Voice-Mail-AOSP";
    public static final String LATEST_RELEASE_API = "https://api.github.com/repos/RishabhDotIn/Voice-Mail-AOSP/releases/latest";
    public static final String TELEGRAM_URL = "https://t.me/tgekaiva";

    public static final class ReleaseInfo {
        public final String tagName;
        public final String title;
        public final String releaseNotes;
        public final String htmlUrl;
        public final String apkAssetName;
        public final String apkDownloadUrl;
        public final long apkSizeBytes;
        public final boolean updateAvailable;

        ReleaseInfo(String tagName, String title, String releaseNotes, String htmlUrl,
                    String apkAssetName, String apkDownloadUrl, long apkSizeBytes, boolean updateAvailable) {
            this.tagName = tagName;
            this.title = title;
            this.releaseNotes = releaseNotes;
            this.htmlUrl = htmlUrl;
            this.apkAssetName = apkAssetName;
            this.apkDownloadUrl = apkDownloadUrl;
            this.apkSizeBytes = apkSizeBytes;
            this.updateAvailable = updateAvailable;
        }
    }

    public interface CheckCallback {
        void onResult(ReleaseInfo release, String errorMessage, boolean networkBlocked);
    }

    public static boolean hasUsableNetworkForApp(Context context) {
        try {
            ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
            if (cm == null) {
                return true;
            }
            Network active = cm.getActiveNetwork();
            if (active == null) {
                return false;
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception ignored) {
            return true;
        }
    }

    public interface DownloadCallback {
        void onProgress(long downloadedBytes, long totalBytes);
        void onComplete(File apkFile, String errorMessage);
    }

    private AppUpdater() {
    }

    public static String getCurrentVersionName(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (info != null && info.versionName != null) {
                return info.versionName;
            }
        } catch (Exception ignored) {
        }
        return "1.1.2";
    }

    public static void checkLatestReleaseAsync(Context context, CheckCallback callback) {
        final Context appCtx = context.getApplicationContext();
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        LiveVoicemailApp.ioExecutor().execute(() -> {
            ReleaseInfo info = null;
            String err = null;
            boolean networkBlocked = false;
            HttpURLConnection conn = null;
            try {
                if (!hasUsableNetworkForApp(appCtx)) {
                    networkBlocked = true;
                    err = "No internet access available for Phone.";
                } else {
                    String currentVer = getCurrentVersionName(appCtx);
                    URL url = new URL(LATEST_RELEASE_API);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(12000);
                    conn.setReadTimeout(12000);
                    conn.setRequestProperty("Accept", "application/vnd.github+json");
                    conn.setRequestProperty("User-Agent", "PhoneLiveVoicemail/" + currentVer);

                    int code = conn.getResponseCode();
                    if (code == 404) {
                        err = "No GitHub releases published yet.";
                    } else if (code < 200 || code >= 300) {
                        err = "GitHub returned HTTP " + code;
                    } else {
                        String jsonText = readStream(conn.getInputStream());
                        JSONObject obj = new JSONObject(jsonText);
                        String tag = obj.optString("tag_name", "").trim();
                        String title = obj.optString("name", tag).trim();
                        String body = obj.optString("body", "").trim();
                        String htmlUrl = obj.optString("html_url", REPO_URL + "/releases");

                        String assetName = "";
                        String downloadUrl = "";
                        long assetSize = 0L;
                        JSONArray assets = obj.optJSONArray("assets");
                        if (assets != null) {
                            for (int i = 0; i < assets.length(); i++) {
                                JSONObject a = assets.optJSONObject(i);
                                if (a == null) {
                                    continue;
                                }
                                String n = a.optString("name", "");
                                if (n.toLowerCase(java.util.Locale.US).endsWith(".apk")) {
                                    assetName = n;
                                    downloadUrl = a.optString("browser_download_url", "");
                                    assetSize = a.optLong("size", 0L);
                                    break;
                                }
                            }
                        }
                        boolean newer = !tag.isEmpty() && isRemoteNewer(tag, currentVer);
                        info = new ReleaseInfo(tag, title, body, htmlUrl, assetName, downloadUrl, assetSize, newer);
                    }
                }
            } catch (UnknownHostException | SocketException e) {
                networkBlocked = true;
                err = e.getMessage() != null ? e.getMessage() : "No network connection";
            } catch (Exception e) {
                err = e.getMessage() != null ? e.getMessage() : "Network error checking GitHub updates";
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
            final ReleaseInfo finalInfo = info;
            final String finalErr = err;
            final boolean finalBlocked = networkBlocked;
            mainHandler.post(() -> callback.onResult(finalInfo, finalErr, finalBlocked));
        });
    }

    public static void downloadApkAsync(Context context, ReleaseInfo release, DownloadCallback callback) {
        final Context appCtx = context.getApplicationContext();
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        LiveVoicemailApp.ioExecutor().execute(() -> {
            File outFile = null;
            String err = null;
            HttpURLConnection conn = null;
            try {
                if (release == null || release.apkDownloadUrl == null || release.apkDownloadUrl.isEmpty()) {
                    throw new IllegalStateException("Release has no downloadable APK asset.");
                }
                File updatesDir = new File(appCtx.getCacheDir(), "updates");
                if (!updatesDir.exists()) {
                    updatesDir.mkdirs();
                }
                File[] existing = updatesDir.listFiles();
                if (existing != null) {
                    for (File old : existing) {
                        if (old.isFile() && old.getName().endsWith(".apk")) {
                            old.delete();
                        }
                    }
                }
                String safeName = sanitizeApkName(release.apkAssetName, release.tagName);
                File tempFile = new File(updatesDir, safeName + ".part");
                File finalFile = new File(updatesDir, safeName);

                URL url = new URL(release.apkDownloadUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", "PhoneLiveVoicemail/" + getCurrentVersionName(appCtx));
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new IllegalStateException("Download failed (HTTP " + code + ")");
                }
                long total = conn.getContentLengthLong();
                if (total <= 0 && release.apkSizeBytes > 0) {
                    total = release.apkSizeBytes;
                }
                final long totalFinal = total;
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(tempFile)) {
                    byte[] buf = new byte[16384];
                    long downloaded = 0L;
                    long lastNotify = 0L;
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                        downloaded += n;
                        long now = System.currentTimeMillis();
                        if (now - lastNotify >= 150) {
                            lastNotify = now;
                            final long dl = downloaded;
                            mainHandler.post(() -> callback.onProgress(dl, totalFinal));
                        }
                    }
                    out.flush();
                    final long finalDl = downloaded;
                    mainHandler.post(() -> callback.onProgress(finalDl, totalFinal));
                }
                if (finalFile.exists()) {
                    finalFile.delete();
                }
                if (!tempFile.renameTo(finalFile) || finalFile.length() < 65536L) {
                    throw new IllegalStateException("Downloaded APK is incomplete.");
                }
                outFile = finalFile;
            } catch (Exception e) {
                err = e.getMessage() != null ? e.getMessage() : "Failed to download update";
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
            final File doneFile = outFile;
            final String finalErr = err;
            mainHandler.post(() -> callback.onComplete(doneFile, finalErr));
        });
    }

    public static void launchSystemApkInstaller(Context context, File apkFile) {
        Uri apkUri = ApkFileProvider.getUriForUpdateApk(apkFile);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        context.startActivity(intent);
    }

    public static void launchRootSelfInstall(File apkFile) {
        String quoted = "'" + apkFile.getAbsolutePath().replace("'", "'\\''") + "'";
        String cmd = "nohup sh -c 'sleep 1 && SZ=$(stat -c%s " + quoted
                + ") && pm install -r -d -S \"$SZ\" < " + quoted
                + " && monkey -p com.poco.livevoicemail 1' >/dev/null 2>&1 </dev/null &";
        try {
            new ProcessBuilder("su", "-c", cmd).start();
        } catch (Exception ignored) {
        }
    }

    public static boolean isRemoteNewer(String remoteTag, String currentVersion) {
        int[] r = parseVersionParts(remoteTag);
        int[] c = parseVersionParts(currentVersion);
        int len = Math.max(r.length, c.length);
        for (int i = 0; i < len; i++) {
            int rv = i < r.length ? r[i] : 0;
            int cv = i < c.length ? c[i] : 0;
            if (rv != cv) {
                return rv > cv;
            }
        }
        return false;
    }

    private static int[] parseVersionParts(String raw) {
        if (raw == null) {
            return new int[]{0};
        }
        String s = raw.trim();
        if (s.startsWith("v") || s.startsWith("V")) {
            s = s.substring(1);
        }
        int dash = s.indexOf('-');
        if (dash > 0) {
            s = s.substring(0, dash);
        }
        String[] segs = s.split("\\.");
        int[] out = new int[segs.length];
        for (int i = 0; i < segs.length; i++) {
            try {
                out[i] = Integer.parseInt(segs[i].replaceAll("[^0-9]", ""));
            } catch (Exception ignored) {
                out[i] = 0;
            }
        }
        return out;
    }

    private static String sanitizeApkName(String assetName, String tagName) {
        String base = (assetName != null && !assetName.trim().isEmpty())
                ? assetName.trim()
                : ("Dialer-Voice-Mail-AOSP-" + (tagName != null ? tagName.trim() : "update") + ".apk");
        base = base.replaceAll("[^A-Za-z0-9._-]", "_");
        if (!base.toLowerCase(java.util.Locale.US).endsWith(".apk")) {
            base = base + ".apk";
        }
        return base;
    }

    private static String readStream(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }
}
