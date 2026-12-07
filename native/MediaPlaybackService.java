package com.vitra.music;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.core.app.NotificationCompat;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.ForwardingPlayer;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaStyleNotificationHelper;

public class MediaPlaybackService extends Service {
    public static final String ACTION_PLAY = "com.vitra.music.PLAY";
    public static final String ACTION_PAUSE = "com.vitra.music.PAUSE";
    public static final String ACTION_RESUME = "com.vitra.music.RESUME";
    public static final String ACTION_STOP = "com.vitra.music.STOP";
    public static final String ACTION_SEEK = "com.vitra.music.SEEK";

    private static final String CH_ID = "vitra_playback";
    private static final int NOTIF_ID = 1001;
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0";

    public interface Listener {
        void onState(boolean playing, boolean loading, boolean ended, String error);
        void onTime(double current, double duration);
        void onAction(String type);
    }

    private static volatile Listener listener;
    public static void setListener(Listener l) { listener = l; }

    private ExoPlayer player;
    private MediaSession mediaSession;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String curTitle = "Vitra";
    private String curArtist = "";
    private boolean loading = false;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (player != null) {
                long dur = player.getDuration();
                double d = dur == C.TIME_UNSET ? 0 : dur / 1000.0;
                double c = Math.max(0, player.getCurrentPosition() / 1000.0);
                if (listener != null) listener.onTime(c, d);
                if (player.isPlaying()) handler.postDelayed(this, 400);
            }
        }
    };

    @OptIn(markerClass = UnstableApi.class)
    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();

        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build();

        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setUserAgent(UA)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(15000);

        player = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(this).setDataSourceFactory(http))
                .setAudioAttributes(attrs, true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();

        ForwardingPlayer fp = new ForwardingPlayer(player) {
            @Override
            public Commands getAvailableCommands() {
                return super.getAvailableCommands().buildUpon()
                        .addAll(COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_PREVIOUS,
                                COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                        .build();
            }

            @Override
            public boolean isCommandAvailable(int command) {
                if (command == COMMAND_SEEK_TO_NEXT || command == COMMAND_SEEK_TO_PREVIOUS
                        || command == COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
                        || command == COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM) {
                    return true;
                }
                return super.isCommandAvailable(command);
            }

            @Override public boolean hasNextMediaItem() { return true; }
            @Override public boolean hasPreviousMediaItem() { return true; }

            @Override
            public void seekToNext() { if (listener != null) listener.onAction("next"); }
            @Override
            public void seekToNextMediaItem() { if (listener != null) listener.onAction("next"); }
            @Override
            public void seekToPrevious() { if (listener != null) listener.onAction("prev"); }
            @Override
            public void seekToPreviousMediaItem() { if (listener != null) listener.onAction("prev"); }
        };

        mediaSession = new MediaSession.Builder(this, fp).build();

        player.addListener(new Player.Listener() {
            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                emitState(false, null);
                updateNotification();
                handler.removeCallbacks(ticker);
                if (isPlaying) handler.post(ticker);
            }

            @Override
            public void onPlaybackStateChanged(int state) {
                loading = (state == Player.STATE_BUFFERING);
                boolean ended = (state == Player.STATE_ENDED);
                emitState(ended, null);
                if (state == Player.STATE_READY && listener != null) {
                    long dur = player.getDuration();
                    listener.onTime(player.getCurrentPosition() / 1000.0, dur == C.TIME_UNSET ? 0 : dur / 1000.0);
                }
                updateNotification();
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                loading = false;
                emitState(false, error.getMessage());
            }
        });
    }

    private void emitState(boolean ended, String err) {
        if (listener != null && player != null) {
            listener.onState(player.isPlaying(), loading, ended, err);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) return START_NOT_STICKY;
        switch (intent.getAction()) {
            case ACTION_PLAY: {
                String url = intent.getStringExtra("url");
                curTitle = intent.getStringExtra("title");
                if (curTitle == null) curTitle = "Vitra";
                curArtist = intent.getStringExtra("artist");
                if (curArtist == null) curArtist = "";
                String art = intent.getStringExtra("art");

                startForeground(NOTIF_ID, buildNotification());

                MediaMetadata.Builder mb = new MediaMetadata.Builder()
                        .setTitle(curTitle)
                        .setArtist(curArtist);
                if (art != null && !art.isEmpty()) mb.setArtworkUri(Uri.parse(art));

                MediaItem item = new MediaItem.Builder()
                        .setUri(url)
                        .setMediaMetadata(mb.build())
                        .build();
                loading = true;
                emitState(false, null);
                player.setMediaItem(item);
                player.prepare();
                player.play();
                break;
            }
            case ACTION_PAUSE:
                if (player != null) player.pause();
                break;
            case ACTION_RESUME:
                if (player != null) player.play();
                break;
            case ACTION_SEEK:
                if (player != null) {
                    long pos = intent.getLongExtra("posMs", 0);
                    player.seekTo(pos);
                    if (listener != null) {
                        long dur = player.getDuration();
                        listener.onTime(pos / 1000.0, dur == C.TIME_UNSET ? 0 : dur / 1000.0);
                    }
                }
                break;
            case ACTION_STOP:
                handler.removeCallbacks(ticker);
                if (player != null) {
                    player.stop();
                    player.clearMediaItems();
                }
                stopForeground(STOP_FOREGROUND_REMOVE);
                break;
        }
        return START_NOT_STICKY;
    }

    @OptIn(markerClass = UnstableApi.class)
    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, CH_ID)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(curTitle)
                .setContentText(curArtist)
                .setContentIntent(pi)
                .setOngoing(player != null && player.isPlaying())
                .setStyle(new MediaStyleNotificationHelper.MediaStyle(mediaSession))
                .build();
    }

    private void updateNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && player != null && player.getMediaItemCount() > 0) {
            nm.notify(NOTIF_ID, buildNotification());
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CH_ID, "Pemutar Musik", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(ticker);
        if (mediaSession != null) mediaSession.release();
        if (player != null) player.release();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) { return null; }
}
