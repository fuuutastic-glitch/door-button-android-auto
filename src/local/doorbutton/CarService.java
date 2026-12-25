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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Shows the doors in Android Auto as a media app with one item per chosen button, named by the user.
 *
 * Only a tap on an item presses its button. Play, resume, media keys and voice searches
 * do nothing, because Android Auto can send those without the driver asking.
 */
public class CarService extends MediaBrowserService {
    static final String ROOT = "root";
    static final String TAB = "door";
    private static final String OPEN = "open:";
    private static final String SETUP = "setup";
    private static final String ANDROID_AUTO = "com.google.android.projection.gearhead";
    private static final long COOLDOWN_MS = 15_000;
    private static final long MESSAGE_MS = 6_000;

    /** The running copy, so changes can reach the car straight away. */
    private static CarService running;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private MediaSession session;
    /** New after every use and restart, so an old or replayed tap cannot open a door. */
    private final Map<String, WidgetHolder.Door> openIds = new LinkedHashMap<>();
    private String usedId;
    /** When each button was last pressed. Separate, so a gate and a garage can follow quickly. */
    private final Map<String, Long> lastPress = new HashMap<>();

    private void renewIds() {
        openIds.clear();
        for (WidgetHolder.Door door : WidgetHolder.get(this).doors()) {
            openIds.put(OPEN + UUID.randomUUID(), door);
        }
        notifyChildrenChanged(TAB); // Gives the list fresh items.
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
        showState(PlaybackState.STATE_NONE, "Door Button", null);
        renewIds();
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
            items.add(item(TAB, "Doors", null, MediaItem.FLAG_BROWSABLE));
        } else if (trusted && TAB.equals(parentId)) {
            for (Map.Entry<String, WidgetHolder.Door> entry : openIds.entrySet()) {
                String problem = WidgetHolder.get(this).problem(entry.getValue());
                items.add(button(entry.getKey(), entry.getValue().title,
                        problem == null ? "Ready" : problem));
            }
            if (items.isEmpty()) {
                items.add(button(SETUP, "Door Button", "Finish setup on the phone"));
            }
        }
        result.sendResult(items);
    }

    private MediaItem button(String id, String title, String subtitle) {
        return new MediaItem(new MediaDescription.Builder()
                .setMediaId(id)
                .setTitle(title)
                .setSubtitle(subtitle)
                .setIconBitmap(picture(R.drawable.ic_open, 320))
                .build(), MediaItem.FLAG_PLAYABLE);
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
        if (SETUP.equals(mediaId)) {
            showState(PlaybackState.STATE_ERROR, "Door Button", "Finish setup on the phone.");
            return;
        }
        if (mediaId != null && mediaId.equals(usedId)) {
            log("Car: ignored repeat request");
            return;
        }
        WidgetHolder.Door door = openIds.get(mediaId);
        renewIds();
        if (door == null) {
            log("Car: refused, out-of-date item");
            showState(PlaybackState.STATE_ERROR, "Door Button", "Go back and tap the button again.");
            return;
        }
        usedId = mediaId;
        Long last = lastPress.get(door.key());
        if (last != null && SystemClock.elapsedRealtime() - last < COOLDOWN_MS) {
            log("Car: " + door.title + " was just pressed, not pressed again");
            showState(PlaybackState.STATE_ERROR, door.title, "Already sent. Wait a few seconds.");
            return;
        }
        openDoor(door);
    }

    private void openDoor(WidgetHolder.Door door) {
        lastPress.put(door.key(), SystemClock.elapsedRealtime());
        // Keeps the phone awake long enough for ButterflyMX to take over. Times out by itself.
        getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "doorbutton:car").acquire(15_000);
        if (WidgetHolder.get(this).press(door, "Car tap")) {
            // Only means the request was sent: the door itself cannot be seen from here.
            showSent(door);
        } else {
            showState(PlaybackState.STATE_ERROR, door.title, "Not sent. Use the ButterflyMX app.");
        }
    }
    /**
     * Shows "Request Sent" with an amber checkmark. No actions and no length, so Android Auto
     * has no play button or track time to draw.
     */
    private void showSent(WidgetHolder.Door door) {
        // With several doors, say which one, so a wrong tap is noticed.
        String watch = openIds.size() > 1 ? door.title + ": watch the door" : "watch the door";
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Request Sent")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, watch)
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

    /** Shows changed names or buttons in the car without reconnecting. */
    static void refresh() {
        if (running != null) {
            running.renewIds();
        }
    }

    private void log(String message) {
        WidgetHolder.get(this).log(message);
    }

    private void showState(int state, String title, String error) {
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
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
