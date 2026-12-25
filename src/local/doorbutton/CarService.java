package local.doorbutton;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser.MediaItem;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.service.media.MediaBrowserService;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Shows the door in Android Auto as a media app with one item, named by the user.
 *
 * Only a tap on that item presses the button. Play, resume, media keys and voice searches
 * do nothing, because Android Auto can send those without the driver asking.
 */
public class CarService extends MediaBrowserService {
    static final String ROOT = "root";
    static final String TAB = "door";
    private static final String OPEN = "open:";
    private static final String ANDROID_AUTO = "com.google.android.projection.gearhead";
    private static final long COOLDOWN_MS = 15_000;
    private static final long MESSAGE_MS = 6_000;

    /** The running copy, so a new name can reach the car straight away. */
    private static CarService running;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private MediaSession session;
    /** Changes after every use and restart, so an old or replayed tap cannot open the door. */
    private String openId = newOpenId();
    private long lastPress = -COOLDOWN_MS;

    private static String newOpenId() {
        return OPEN + UUID.randomUUID();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        session = new MediaSession(this, "DoorButton");
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                log("Car: ignored play/resume");
            }

            @Override
            public void onPlayFromMediaId(String mediaId, Bundle extras) {
                tapped(mediaId);
            }
        });
        session.setActive(true);
        setSessionToken(session.getSessionToken());
        showState(PlaybackState.STATE_NONE, null);
        running = this;
    }

    @Override
    public void onDestroy() {
        running = null;
        handler.removeCallbacksAndMessages(null);
        session.release();
        super.onDestroy();
    }

    @Override
    public BrowserRoot onGetRoot(String clientPackage, int clientUid, Bundle hints) {
        String[] owned = getPackageManager().getPackagesForUid(clientUid);
        if (owned == null || !Arrays.asList(owned).contains(clientPackage)) {
            return null;
        }
        if (hints != null && hints.getBoolean(BrowserRoot.EXTRA_RECENT)) {
            return null; // Nothing to resume.
        }
        if (!ANDROID_AUTO.equals(clientPackage) && !getPackageName().equals(clientPackage)) {
            log("Car: turned away " + clientPackage);
            return null;
        }
        log("Car: connected to " + clientPackage);
        return new BrowserRoot(ROOT, null);
    }

    @Override
    public void onLoadChildren(String parentId, Result<List<MediaItem>> result) {
        List<MediaItem> items = new ArrayList<>();
        // The framework only checks the root at connection time, so check the caller here too.
        String caller = getCurrentBrowserInfo().getPackageName();
        boolean trusted = ANDROID_AUTO.equals(caller) || getPackageName().equals(caller);
        if (trusted && ROOT.equals(parentId)) {
            // Android Auto shows this level as a tab, which it may open by itself.
            items.add(item(TAB, "Door", null, MediaItem.FLAG_BROWSABLE));
        } else if (trusted && TAB.equals(parentId)) {
            String problem = WidgetHolder.get(this).problem();
            items.add(new MediaItem(new MediaDescription.Builder()
                    .setMediaId(openId)
                    .setTitle(WidgetHolder.get(this).title())
                    .setSubtitle(problem == null ? "Ready" : problem)
                    .setIconBitmap(picture(R.drawable.ic_open, 320))
                    .build(), MediaItem.FLAG_PLAYABLE));
        }
        result.sendResult(items);
    }

    /** Drawn here because Android Auto turns icons it loads by address into plain white. */
    private Bitmap picture(int drawable, int size) {
        Drawable icon = getDrawable(drawable);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        icon.setBounds(0, 0, size, size);
        icon.draw(new Canvas(bitmap));
        return bitmap;
    }

    private static MediaItem item(String id, String title, String subtitle, int flag) {
        return new MediaItem(new MediaDescription.Builder()
                .setMediaId(id).setTitle(title).setSubtitle(subtitle).build(), flag);
    }

    private void tapped(String mediaId) {
        if (coolingDown()) {
            return;
        }
        boolean current = openId.equals(mediaId);
        openId = newOpenId();
        notifyChildrenChanged(TAB); // Gives the list a fresh item.
        if (!current) {
            log("Car: refused, out-of-date item");
            showState(PlaybackState.STATE_ERROR, "Go back and tap the button again.");
            return;
        }
        openDoor("Car tap");
    }

    private boolean coolingDown() {
        if (SystemClock.elapsedRealtime() - lastPress < COOLDOWN_MS) {
            log("Car: ignored repeat request");
            return true;
        }
        return false;
    }

    private void openDoor(String reason) {
        lastPress = SystemClock.elapsedRealtime();
        // Keeps the phone awake long enough for ButterflyMX to take over. Times out by itself.
        getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "doorbutton:car").acquire(15_000);
        if (WidgetHolder.get(this).press(reason)) {
            // Only means the request was sent: the door itself cannot be seen from here.
            showSent();
        } else {
            showState(PlaybackState.STATE_ERROR, "Not sent. Use the ButterflyMX app.");
        }
    }

    /**
     * Shows "Request Sent" with an amber checkmark. No actions and no length, so Android Auto
     * has no play button or track time to draw.
     */
    private void showSent() {
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Request Sent")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "watch the door")
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, picture(R.drawable.ic_sent, 320))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, -1)
                .build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(0)
                .setState(PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0)
                .build());
        clearSoon();
    }

    /** Clears the message, so reopening the app shows the button again. */
    private void clearSoon() {
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(() -> {
            session.setMetadata(null);
            session.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY_FROM_MEDIA_ID)
                    .setState(PlaybackState.STATE_NONE, 0, 0)
                    .build());
        }, MESSAGE_MS);
    }

    /** Shows the new name or button in the car without reconnecting. */
    static void refresh() {
        if (running != null) {
            running.notifyChildrenChanged(TAB);
        }
    }

    private void log(String message) {
        WidgetHolder.get(this).log(message);
    }

    private void showState(int state, String error) {
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, WidgetHolder.get(this).title())
                .build());
        PlaybackState.Builder builder = new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY_FROM_MEDIA_ID)
                .setState(state, 0, 0);
        if (error != null) {
            builder.setErrorMessage(error);
            clearSoon();
        }
        session.setPlaybackState(builder.build());
    }
}
