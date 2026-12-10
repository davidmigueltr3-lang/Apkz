package com.meuapp.radarbrasil;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.JsResult;
import android.webkit.MimeTypeMap;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import androidx.webkit.WebViewAssetLoader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final int REQ_MEDIA = 1001;
    private static final int REQ_FILE = 1002;
    private static final int REQ_PICK = 1003;
    private static final int REQ_SPEECH = 1004;
    private static final String HOST = "appassets.androidplatform.net";
    private static final String HOOK = "(function(){if(window.__dlHook)return;window.__dlHook=1;"
            + "var o=HTMLAnchorElement.prototype.click;"
            + "HTMLAnchorElement.prototype.click=function(){if(this.hasAttribute('download'))window.__dlName=this.getAttribute('download')||'';return o.apply(this,arguments);};"
            + "document.addEventListener('click',function(e){var a=e.target&&e.target.closest?e.target.closest('a[download]'):null;if(a)window.__dlName=a.getAttribute('download')||'';},true);})();";
    private WebView webView;
    private PermissionRequest pendingRequest;
    private ValueCallback<Uri[]> fileCallback;
    private String pickId;
    private SpeechRecognizer recognizer;
    private boolean speechOn;
    private int speechFails;
    private String speechLang = "pt-BR";
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        webView = new WebView(this);
        setContentView(webView);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                return loader.shouldInterceptRequest(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                if (HOST.equals(u.getHost())) return false;
                openExternal(u);
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript(HOOK, null);
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> handleWebPermission(request));
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType(pickType(params.getAcceptTypes()));
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                try {
                    startActivityForResult(i, REQ_FILE);
                } catch (Exception e) {
                    fileCallback = null;
                    callback.onReceiveValue(null);
                    Toast.makeText(MainActivity.this, "Não foi possível abrir o seletor de arquivos", Toast.LENGTH_LONG).show();
                }
                return true;
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this).setMessage(message)
                        .setPositiveButton("OK", (d, w) -> result.confirm())
                        .setOnCancelListener(d -> result.cancel()).show();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this).setMessage(message)
                        .setPositiveButton("OK", (d, w) -> result.confirm())
                        .setNegativeButton("Cancelar", (d, w) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel()).show();
                return true;
            }
        });
        webView.addJavascriptInterface(new Bridge(), "NativeBridge");
        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            if (url.startsWith("blob:")) {
                webView.evaluateJavascript(
                        "(function(){var n=window.__dlName||'';window.__dlName='';"
                        + "var x=new XMLHttpRequest();x.open('GET','" + url + "',true);"
                        + "x.responseType='blob';x.onload=function(){var r=new FileReader();"
                        + "r.onloadend=function(){NativeBridge.save(r.result,n);};"
                        + "r.readAsDataURL(x.response);};x.send();})()", null);
            } else if (url.startsWith("data:")) {
                new Bridge().save(url, "");
            } else {
                openExternal(Uri.parse(url));
            }
        });
        webView.loadUrl("https://" + HOST + "/assets/index.html");
    }

    private String pickType(String[] accept) {
        if (accept == null) return "*/*";
        String top = null;
        for (String a : accept) {
            if (a == null) continue;
            a = a.trim();
            if (a.isEmpty()) continue;
            int sl = a.indexOf('/');
            if (sl <= 0) return "*/*";
            String t = a.substring(0, sl);
            if (top == null) top = t; else if (!top.equals(t)) return "*/*";
        }
        return top == null ? "*/*" : top + "/*";
    }

    private void openExternal(Uri u) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, u));
        } catch (Exception e) {
            Toast.makeText(this, "Não há app para abrir este link", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK) {
            final String id = pickId;
            pickId = null;
            if (id == null) return;
            if (resultCode != RESULT_OK || data == null || data.getData() == null) {
                sendPick(id, "", "", "");
                return;
            }
            final Uri uri = data.getData();
            new Thread(() -> {
                try {
                    String name = "arquivo";
                    Cursor c = getContentResolver().query(uri, null, null, null, null);
                    if (c != null) {
                        try {
                            if (c.moveToFirst()) {
                                int ix = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                                if (ix >= 0 && c.getString(ix) != null) name = c.getString(ix);
                            }
                        } finally {
                            c.close();
                        }
                    }
                    String mime = getContentResolver().getType(uri);
                    if (mime == null) mime = "application/octet-stream";
                    InputStream in = getContentResolver().openInputStream(uri);
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                    in.close();
                    sendPick(id, name, mime, Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP));
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this, "Não consegui ler o arquivo escolhido", Toast.LENGTH_LONG).show());
                    sendPick(id, "", "", "");
                }
            }).start();
            return;
        }
        if (requestCode != REQ_FILE || fileCallback == null) return;
        Uri[] result = null;
        if (resultCode == RESULT_OK && data != null) {
            result = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
        }
        fileCallback.onReceiveValue(result);
        fileCallback = null;
    }

    private void sendPick(final String id, final String name, final String mime, final String b64) {
        runOnUiThread(() -> webView.evaluateJavascript("window.__nativePick(" + JSONObject.quote(id) + ","
                + JSONObject.quote(name) + "," + JSONObject.quote(mime) + "," + JSONObject.quote(b64) + ")", null));
    }

    private void speechJs(String kind, String text) {
        final String code = "window.__nativeSpeech&&window.__nativeSpeech(" + JSONObject.quote(kind) + "," + JSONObject.quote(text) + ")";
        runOnUiThread(() -> webView.evaluateJavascript(code, null));
    }

    private void speechPick(Bundle b, String kind) {
        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (r != null && !r.isEmpty()) speechJs(kind, r.get(0));
    }

    private Intent speechIntent() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, speechLang);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
        return i;
    }

    private void speechRestart(long delay) {
        uiHandler.postDelayed(() -> {
            if (!speechOn || recognizer == null) return;
            try {
                recognizer.startListening(speechIntent());
            } catch (Exception e) {
                speechFails++;
            }
        }, delay);
    }

    private void speechBegin() {
        if (!speechOn) return;
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            speechOn = false;
            speechJs("error", "unavail");
            return;
        }
        speechFails = 0;
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) { speechJs("ready", ""); }
                @Override public void onBeginningOfSpeech() { }
                @Override public void onRmsChanged(float rmsdB) { }
                @Override public void onBufferReceived(byte[] buffer) { }
                @Override public void onEndOfSpeech() { }
                @Override public void onEvent(int eventType, Bundle params) { }
                @Override public void onPartialResults(Bundle partialResults) { speechPick(partialResults, "partial"); }
                @Override public void onResults(Bundle results) {
                    speechFails = 0;
                    speechPick(results, "final");
                    speechRestart(150);
                }
                @Override public void onError(int error) {
                    if (!speechOn) return;
                    if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        speechOn = false;
                        speechJs("error", "perm");
                        return;
                    }
                    if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        speechFails++;
                        if (speechFails >= 4) {
                            speechOn = false;
                            speechJs("error", (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) ? "net" : "fail");
                            return;
                        }
                    }
                    speechRestart(error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ? 600 : 200);
                }
            });
        }
        speechRestart(0);
    }

    private void speechStop() {
        speechOn = false;
        uiHandler.removeCallbacksAndMessages(null);
        if (recognizer != null) {
            try {
                recognizer.cancel();
                recognizer.destroy();
            } catch (Exception e) { }
            recognizer = null;
        }
    }

    @Override
    protected void onDestroy() {
        speechStop();
        super.onDestroy();
    }

    private boolean has(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    private void handleWebPermission(PermissionRequest request) {
        List<String> missing = new ArrayList<>();
        for (String r : request.getResources()) {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r) && !has(Manifest.permission.CAMERA)) missing.add(Manifest.permission.CAMERA);
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r) && !has(Manifest.permission.RECORD_AUDIO)) missing.add(Manifest.permission.RECORD_AUDIO);
        }
        if (missing.isEmpty()) {
            request.grant(request.getResources());
        } else {
            pendingRequest = request;
            requestPermissions(missing.toArray(new String[0]), REQ_MEDIA);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_SPEECH) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                speechBegin();
            } else {
                speechOn = false;
                speechJs("error", "perm");
            }
            return;
        }
        if (requestCode != REQ_MEDIA || pendingRequest == null) return;
        List<String> ok = new ArrayList<>();
        for (String r : pendingRequest.getResources()) {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r) && has(Manifest.permission.CAMERA)) ok.add(r);
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r) && has(Manifest.permission.RECORD_AUDIO)) ok.add(r);
        }
        if (ok.isEmpty()) pendingRequest.deny(); else pendingRequest.grant(ok.toArray(new String[0]));
        pendingRequest = null;
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) webView.goBack(); else super.onBackPressed();
    }

    private class Bridge {
        @JavascriptInterface
        public void pick(final String accept, final String id) {
            runOnUiThread(() -> {
                try {
                    pickId = id;
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType(pickType(accept == null ? null : accept.split(",")));
                    startActivityForResult(i, REQ_PICK);
                } catch (Exception e) {
                    pickId = null;
                    Toast.makeText(MainActivity.this, "Não foi possível abrir o seletor de arquivos", Toast.LENGTH_LONG).show();
                    sendPick(id, "", "", "");
                }
            });
        }

        @JavascriptInterface
        public void startSpeech(final String lang) {
            runOnUiThread(() -> {
                speechLang = (lang == null || lang.isEmpty()) ? "pt-BR" : lang;
                speechOn = true;
                if (has(Manifest.permission.RECORD_AUDIO)) speechBegin();
                else requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_SPEECH);
            });
        }

        @JavascriptInterface
        public void stopSpeech() {
            runOnUiThread(() -> speechStop());
        }

        @JavascriptInterface
        public void save(String dataUrl, String name) {
            try {
                int comma = dataUrl.indexOf(',');
                String head = dataUrl.substring(5, comma);
                String mime = head.split(";")[0];
                if (mime.isEmpty()) mime = "text/plain";
                byte[] bytes = head.contains(";base64")
                        ? Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT)
                        : Uri.decode(dataUrl.substring(comma + 1)).getBytes(StandardCharsets.UTF_8);
                String fname;
                if (name != null && !name.trim().isEmpty()) {
                    fname = name.trim().replace('/', '_');
                    int dot = fname.lastIndexOf('.');
                    if (dot > 0) {
                        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(fname.substring(dot + 1).toLowerCase(Locale.ROOT));
                        if (m != null) mime = m;
                    }
                } else {
                    String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
                    if (ext == null) ext = "bin";
                    fname = "arquivo-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + "." + ext;
                }
                final String shown = fname;
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, fname);
                v.put(MediaStore.Downloads.MIME_TYPE, mime);
                v.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                OutputStream out = getContentResolver().openOutputStream(uri);
                out.write(bytes);
                out.close();
                v.clear();
                v.put(MediaStore.Downloads.IS_PENDING, 0);
                getContentResolver().update(uri, v, null, null);
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "Salvo em Downloads: " + shown, Toast.LENGTH_LONG).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "Não foi possível salvar o arquivo", Toast.LENGTH_LONG).show());
            }
        }
    }
}
