package com.vitra.music;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.text.TextUtils;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.search.SearchExtractor;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.MediaFormat;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@CapacitorPlugin(name = "YTMusic")
public class YTMusicPlugin extends Plugin {
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0";
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private static volatile boolean npInit = false;

    private synchronized void ensureNewPipe() {
        if (!npInit) {
            NewPipe.init(new SimpleDownloader(), new Localization("id", "ID"));
            npInit = true;
        }
    }

    @Override
    public void load() {
        MediaPlaybackService.setListener(new MediaPlaybackService.Listener() {
            @Override
            public void onState(boolean playing, boolean loading, boolean ended, String error) {
                JSObject d = new JSObject();
                d.put("playing", playing);
                d.put("loading", loading);
                d.put("ended", ended);
                if (error != null) d.put("error", error);
                notifyListeners("state", d);
            }

            @Override
            public void onTime(double current, double duration) {
                JSObject d = new JSObject();
                d.put("currentTime", current);
                d.put("duration", duration);
                notifyListeners("time", d);
            }

            @Override
            public void onAction(String type) {
                JSObject d = new JSObject();
                d.put("type", type);
                notifyListeners("action", d);
            }
        });

        if (Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(getContext(), Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(getActivity(),
                        new String[]{Manifest.permission.POST_NOTIFICATIONS}, 101);
            }
        }
    }

    @PluginMethod
    public void search(PluginCall call) {
        String q = call.getString("query", "").trim();
        if (q.isEmpty()) {
            call.resolve(new JSObject().put("items", new JSArray()));
            return;
        }
        pool.execute(() -> {
            try {
                ensureNewPipe();
                List<InfoItem> items = runSearch(q, Collections.singletonList("music_songs"));
                if (items.isEmpty()) {
                    items = runSearch(q, Collections.emptyList());
                }
                JSArray arr = new JSArray();
                for (InfoItem it : items) {
                    if (!(it instanceof StreamInfoItem)) continue;
                    StreamInfoItem s = (StreamInfoItem) it;
                    if (s.getDuration() <= 0) continue; // skip live stream
                    String art = "";
                    List<Image> thumbs = s.getThumbnails();
                    if (thumbs != null && !thumbs.isEmpty()) {
                        art = thumbs.get(thumbs.size() - 1).getUrl();
                    }
                    String vidUrl = s.getUrl();
                    String vidId = vidUrl;
                    int idx = vidUrl.indexOf("v=");
                    if (idx >= 0) {
                        vidId = vidUrl.substring(idx + 2);
                        int amp = vidId.indexOf('&');
                        if (amp > 0) vidId = vidId.substring(0, amp);
                    }
                    JSObject o = new JSObject();
                    o.put("id", vidId);
                    o.put("url", vidUrl);
                    o.put("title", s.getName());
                    o.put("artist", cleanArtist(s.getUploaderName()));
                    o.put("dur", s.getDuration());
                    o.put("art", art);
                    arr.put(o);
                    if (arr.length() >= 20) break;
                }
                call.resolve(new JSObject().put("items", arr));
            } catch (Exception e) {
                call.reject("Search gagal: " + e.getMessage(), e);
            }
        });
    }

    private List<InfoItem> runSearch(String q, List<String> filters) throws Exception {
        SearchExtractor ext = ServiceList.YouTube.getSearchExtractor(q, filters, "");
        ext.fetchPage();
        return ext.getInitialPage().getItems();
    }

    private String cleanArtist(String a) {
        if (a == null) return "Unknown";
        return a.replace(" - Topic", "").trim();
    }

    @PluginMethod
    public void getStream(PluginCall call) {
        String url = call.getString("url", "");
        if (url.isEmpty()) {
            call.reject("URL kosong");
            return;
        }
        pool.execute(() -> {
            try {
                ensureNewPipe();
                StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, url);
                List<AudioStream> streams = info.getAudioStreams();
                AudioStream best = null;
                for (AudioStream s : streams) {
                    if (s.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP || !s.isUrl()) continue;
                    if (best == null) {
                        best = s;
                    } else {
                        boolean sM4a = s.getFormat() == MediaFormat.M4A;
                        boolean bM4a = best.getFormat() == MediaFormat.M4A;
                        if (sM4a && !bM4a) {
                            best = s;
                        } else if (sM4a == bM4a && s.getAverageBitrate() > best.getAverageBitrate()) {
                            best = s;
                        }
                    }
                }
                if (best == null) {
                    call.reject("Stream audio tidak tersedia");
                    return;
                }
                JSObject res = new JSObject();
                res.put("url", best.getContent());
                res.put("dur", info.getDuration());
                res.put("title", info.getName());
                res.put("artist", cleanArtist(info.getUploaderName()));
                call.resolve(res);
            } catch (Exception e) {
                call.reject("Extract gagal: " + e.getMessage(), e);
            }
        });
    }

    @PluginMethod
    public void play(PluginCall call) {
        String url = call.getString("url", "");
        if (url.isEmpty()) {
            call.reject("Stream URL kosong");
            return;
        }
        Intent i = new Intent(getContext(), MediaPlaybackService.class);
        i.setAction(MediaPlaybackService.ACTION_PLAY);
        i.putExtra("url", url);
        i.putExtra("title", call.getString("title", "Vitra"));
        i.putExtra("artist", call.getString("artist", ""));
        i.putExtra("art", call.getString("art", ""));
        ContextCompat.startForegroundService(getContext(), i);
        call.resolve();
    }

    @PluginMethod
    public void pause(PluginCall call) {
        sendCmd(MediaPlaybackService.ACTION_PAUSE);
        call.resolve();
    }

    @PluginMethod
    public void resume(PluginCall call) {
        sendCmd(MediaPlaybackService.ACTION_RESUME);
        call.resolve();
    }

    @PluginMethod
    public void stop(PluginCall call) {
        sendCmd(MediaPlaybackService.ACTION_STOP);
        call.resolve();
    }

    @PluginMethod
    public void seek(PluginCall call) {
        double sec = call.getDouble("position", 0.0);
        Intent i = new Intent(getContext(), MediaPlaybackService.class);
        i.setAction(MediaPlaybackService.ACTION_SEEK);
        i.putExtra("posMs", (long) (sec * 1000L));
        getContext().startService(i);
        call.resolve();
    }

    private void sendCmd(String action) {
        Intent i = new Intent(getContext(), MediaPlaybackService.class);
        i.setAction(action);
        getContext().startService(i);
    }

    private static class SimpleDownloader extends Downloader {
        @Override
        public Response execute(Request request) throws IOException, ReCaptchaException {
            HttpURLConnection c = (HttpURLConnection) new URL(request.url()).openConnection();
            c.setRequestMethod(request.httpMethod());
            c.setConnectTimeout(15000);
            c.setReadTimeout(15000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", UA);

            Map<String, List<String>> hdrs = request.headers();
            if (hdrs != null) {
                for (Map.Entry<String, List<String>> e : hdrs.entrySet()) {
                    if (!e.getValue().isEmpty()) {
                        c.setRequestProperty(e.getKey(), TextUtils.join(", ", e.getValue()));
                    }
                }
            }
            byte[] data = request.dataToSend();
            if (data != null && data.length > 0) {
                c.setDoOutput(true);
                try (OutputStream os = c.getOutputStream()) {
                    os.write(data);
                }
            }
            int code = c.getResponseCode();
            if (code == 429) {
                throw new ReCaptchaException("reCaptcha Challenge requested", request.url());
            }
            InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String body = "";
            if (is != null) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int r;
                while ((r = is.read(buf)) != -1) bos.write(buf, 0, r);
                body = new String(bos.toByteArray(), StandardCharsets.UTF_8);
                is.close();
            }
            return new Response(code, c.getResponseMessage(), c.getHeaderFields(), body, c.getURL().toString());
        }
    }
}
