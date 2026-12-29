package com.courtside.yuping;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.net.Uri;
import android.webkit.WebChromeClient;
import java.net.Inet4Address;
import java.net.NetworkInterface;
import java.util.Enumeration;

public class MainActivity extends Activity {
    private static final int REQ_PICK_FILE = 4101;
    private WebView web;
    private MiniSyncServer server;
    private ValueCallback<Uri[]> pendingFileCallback;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        web = new WebView(this);
        web.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        web.setBackgroundColor(0xFFF3F5F1);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(100);

        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (pendingFileCallback != null) {
                    pendingFileCallback.onReceiveValue(null);
                    pendingFileCallback = null;
                }
                pendingFileCallback = cb;
                try {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/csv", "text/comma-separated-values", "text/plain", "application/vnd.ms-excel", "application/octet-stream"});
                    // 让系统文件选择器直接定位到手机默认的 Download 目录
                    i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, downloadsUri());
                    startActivityForResult(i, REQ_PICK_FILE);
                    return true;
                } catch (Exception e) {
                    pendingFileCallback = null;
                    return false;
                }
            }
        });
        web.addJavascriptInterface(new OrientationBridge(), "AndroidHost");
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.loadUrl("file:///android_asset/index.html");

        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        setContentView(web);
    }

    private class OrientationBridge {
        @JavascriptInterface
        public String saveCsv(String name, String text) {
            return MainActivity.this.saveCsv(name, text);
        }

        @JavascriptInterface
        public String startServer(int port) {
            try {
                if (server == null) server = new MiniSyncServer(getFilesDir());
                int p = server.start(port);
                return "ok:" + p + ":" + localIp();
            } catch (Exception e) {
                return "err:" + e.getMessage();
            }
        }

        @JavascriptInterface
        public String exitApp() {
            runOnUiThread(new Runnable() {
                public void run() {
                    moveTaskToBack(true);
                    finish();
                }
            });
            return "ok";
        }

        @JavascriptInterface
        public String stopServer() {
            try { if (server != null) server.stop(); return "ok"; } catch (Exception e) { return "err"; }
        }

        @JavascriptInterface
        public String serverState() {
            boolean on = server != null && server.isRunning();
            return on + ":" + localIp();
        }

        @JavascriptInterface
        public String localIp() {
            return getLocalIp();
        }

        @JavascriptInterface
        public String copyText(String text) {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                ClipData cd = ClipData.newPlainText("羽乒赛务", String.valueOf(text));
                cm.setPrimaryClip(cd);
                return "ok";
            } catch (Exception e) {
                return "err:" + e.getMessage();
            }
        }

        @JavascriptInterface
        public String deleteCsvBackups(String prefix) {
            return MainActivity.this.deleteCsvBackups(prefix);
        }

        @JavascriptInterface
        public String saveText(String name, String text) {
            try {
                java.io.File dir = getExternalFilesDir(null);
                if (dir == null) dir = getFilesDir();
                java.io.File f = new java.io.File(dir, name);
                java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                fo.write(String.valueOf(text).getBytes("UTF-8"));
                fo.close();
                return f.getAbsolutePath();
            } catch (Exception e) {
                return "err:" + e.getMessage();
            }
        }

        @JavascriptInterface
        public void setOrientation(final String mode) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    setRequestedOrientation("landscape".equals(mode)
                            ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                }
            });
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_PICK_FILE) {
            if (pendingFileCallback == null) return;
            Uri[] out = null;
            if (resultCode == Activity.RESULT_OK && data != null) {
                if (data.getData() != null) {
                    out = new Uri[]{data.getData()};
                } else if (data.getClipData() != null) {
                    int n = data.getClipData().getItemCount();
                    out = new Uri[n];
                    for (int i = 0; i < n; i++) out[i] = data.getClipData().getItemAt(i).getUri();
                }
            }
            pendingFileCallback.onReceiveValue(out);
            pendingFileCallback = null;
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    private String getLocalIp() {
        // 只认 Wi-Fi / 热点 / 有线网卡，避开 rmnet、ccmni 等移动数据地址
        try {
            java.util.List<String> wifi = new java.util.ArrayList<>();
            java.util.List<String> other = new java.util.ArrayList<>();
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String nm = ni.getName() == null ? "" : ni.getName().toLowerCase(java.util.Locale.ROOT);
                Enumeration<java.net.InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    java.net.InetAddress a = addrs.nextElement();
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
                    String ip = a.getHostAddress();
                    if (ip == null || ip.startsWith("127.") || ip.startsWith("169.254.")) continue;
                    boolean isWifi = nm.startsWith("wlan") || nm.startsWith("ap") || nm.startsWith("softap") || nm.startsWith("eth");
                    (isWifi ? wifi : other).add(ip);
                }
            }
            if (!wifi.isEmpty()) return wifi.get(0);
            // 没有任何 Wi-Fi 地址时，明确返回空串，让界面提示"未连 Wi-Fi"，不再回落到移动数据
            return "";
        } catch (Exception ignored) {}
        return "";
    }

    /** 导出 CSV 到公共「Download」，返回可读路径 */
    @JavascriptInterface
    public String saveCsv(String name, String text) {
        String safe = String.valueOf(name == null ? "export.csv" : name).replace("/", "_");
        byte[] bytes;
        try { bytes = String.valueOf(text).getBytes("UTF-8"); } catch (Exception e) { bytes = String.valueOf(text).getBytes(); }
        String target = "";
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues cv = new android.content.ContentValues();
                cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, safe);
                cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/csv");
                cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Download");
                cv.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1);
                android.net.Uri uri = getContentResolver().insert(
                        android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) {
                    cv.remove(android.provider.MediaStore.MediaColumns.IS_PENDING);
                    uri = getContentResolver().insert(
                            android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                }
                if (uri == null) return "err:mediastore";
                java.io.OutputStream os = getContentResolver().openOutputStream(uri);
                if (os == null) return "err:open";
                os.write(bytes);
                os.flush();
                os.close();
                try {
                    android.content.ContentValues done = new android.content.ContentValues();
                    done.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0);
                    getContentResolver().update(uri, done, null, null);
                } catch (Exception ignored) {}
                target = "/storage/emulated/0/Download/" + safe;
            } else {
                java.io.File dir = android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOWNLOADS);
                if (!dir.exists()) dir.mkdirs();
                java.io.File f = new java.io.File(dir, safe);
                java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                fo.write(bytes);
                fo.flush();
                fo.close();
                target = f.getAbsolutePath();
            }
        } catch (Exception e) {
            // 再兜底：直接写公共 Download，再不济才写 App 私有目录
            try {
                java.io.File pub = android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOWNLOADS);
                if (!pub.exists()) pub.mkdirs();
                java.io.File pf = new java.io.File(pub, safe);
                java.io.FileOutputStream pfo = new java.io.FileOutputStream(pf);
                pfo.write(bytes);
                pfo.flush();
                pfo.close();
                return pf.getAbsolutePath();
            } catch (Exception ignored) {}
            try {
                java.io.File dir = getExternalFilesDir(null);
                if (dir == null) dir = getFilesDir();
                java.io.File f = new java.io.File(dir, safe);
                java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                fo.write(bytes);
                fo.close();
                return "err:" + e.getMessage() + "（已存到 " + f.getAbsolutePath() + "）";
            } catch (Exception e2) {
                return "err:" + e.getMessage();
            }
        }
        return target;
    }

    /** DocumentsUI 的 Download 目录文档 URI，取不到时退回 MediaStore 的 Download 集合 */
    private Uri downloadsUri() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                return android.provider.DocumentsContract.buildDocumentUri(
                        "com.android.providers.downloads.documents",
                        "raw:/storage/emulated/0/Download");
            }
        } catch (Exception ignored) {}
        try {
            return android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        } catch (Exception e) {
            return Uri.parse("content://com.android.providers.downloads.documents/document/raw%3A%2Fstorage%2Femulated%2F0%2FDownload");
        }
    }

    /** 删除 Download 与 App 目录里以 prefix 开头的 CSV 备份（prefix 为空则清全部 CSV） */
    public String deleteCsvBackups(String prefix) {
        String pf = String.valueOf(prefix == null ? "" : prefix).trim();
        int n = 0;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                String sel = android.provider.MediaStore.MediaColumns.MIME_TYPE + "=?";
                String[] args = new String[]{"text/csv"};
                if (pf.length() > 0) {
                    sel += " AND " + android.provider.MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?";
                    args = new String[]{"text/csv", pf + "%"};
                }
                n += getContentResolver().delete(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, sel, args);
            }
        } catch (Exception ignored) {}
        try {
            java.io.File pub = android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS);
            n += purgeDir(pub, pf);
        } catch (Exception ignored) {}
        try {
            java.io.File ext = getExternalFilesDir(null);
            if (ext != null) n += purgeDir(ext, pf);
            n += purgeDir(getFilesDir(), pf);
        } catch (Exception ignored) {}
        return "ok:" + n;
    }

    private int purgeDir(java.io.File dir, String pf) {
        int del = 0;
        if (dir == null || !dir.exists()) return 0;
        java.io.File[] fs = dir.listFiles();
        if (fs == null) return 0;
        for (java.io.File f : fs) {
            if (!f.isFile()) continue;
            String nm = f.getName();
            if (!nm.toLowerCase().endsWith(".csv")) continue;
            if (pf.length() > 0 && !nm.startsWith(pf)) continue;
            if (f.delete()) del++;
        }
        return del;
    }

    @Override
    public void onBackPressed() {
        if (web == null) { super.onBackPressed(); return; }
        // 记分页横屏时，返回键先退出记分页（回赛程），而不是直接退出 App
        web.evaluateJavascript("(function(){var b=document.querySelector('.land-back');if(b){b.click();return 1}return 0})()",
                new ValueCallback<String>() {
                    @Override
                    public void onReceiveValue(String v) {
                        if (!"1".equals(v)) {
                            if (web.canGoBack()) web.goBack();
                            else MainActivity.super.onBackPressed();
                        }
                    }
                });
    }

    @Override
    protected void onPause() {
        if (web != null) {
            web.evaluateJavascript("window.__ybAutoSave && window.__ybAutoSave();", null);
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (pendingFileCallback != null) {
            pendingFileCallback.onReceiveValue(null);
            pendingFileCallback = null;
        }
        if (web != null) {
            if (server != null) server.stop();
            web.loadUrl("about:blank");
            web.destroy();
        }
        super.onDestroy();
    }
}
