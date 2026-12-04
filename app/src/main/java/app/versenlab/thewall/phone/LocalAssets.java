package app.versenlab.thewall.phone;

import android.content.Context;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Serves the app's own files to its WebViews at https://wall.local/. It has to look
 * like https: getUserMedia and wasm streaming both need a secure origin, and file://
 * isn't one. No request ever leaves the phone, and anything else is refused.
 */
final class LocalAssets {
    private LocalAssets() {}

    static final String ORIGIN = "https://wall.local";

    private static final Map<String, String> TYPES = new HashMap<>();
    static {
        TYPES.put("html", "text/html");
        TYPES.put("js", "text/javascript");
        TYPES.put("mjs", "text/javascript");
        TYPES.put("css", "text/css");
        TYPES.put("wasm", "application/wasm");
        TYPES.put("task", "application/octet-stream");
    }

    /** What the phone adds to the desktop's gate page, without changing the desktop's file. */
    private static final String GATE_HEAD =
            "<link rel=\"stylesheet\" href=\"/phone/gate-phone.css\"><script src=\"/phone/bridge.js\"></script></head>";

    static WebResourceResponse serve(Context ctx, WebResourceRequest req) {
        Uri url = req.getUrl();
        if (!"wall.local".equals(url.getHost())) return refused();
        String path = url.getPath();
        if (path == null || path.contains("..")) return refused();
        String asset = path.startsWith("/") ? path.substring(1) : path;
        if (!asset.startsWith("ui/") && !asset.startsWith("lib/") && !asset.startsWith("phone/")) return refused();
        String ext = asset.substring(asset.lastIndexOf('.') + 1);
        String type = TYPES.getOrDefault(ext, "application/octet-stream");
        try {
            InputStream in = ctx.getAssets().open(asset);
            if (asset.equals("ui/gate.html")) {
                String html = new String(readAll(in), StandardCharsets.UTF_8).replace("</head>", GATE_HEAD);
                in = new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8));
            }
            return new WebResourceResponse(type, type.startsWith("text/") ? "utf-8" : null, in);
        } catch (IOException e) {
            return refused();
        }
    }

    private static WebResourceResponse refused() {
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, new ByteArrayInputStream(new byte[0]));
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
    }
}
