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
 * Shows the doors in Android Auto as a media app with one item per chosen button.
 *
 * Only a tap on an item presses its button. Play, resume and media keys do nothing,
 * because Android Auto can send those without the driver asking.
 */
public class CarService extends MediaBrowserService {
    static final String ROOT = "root";
    static final String TAB = "door";
    private static final String OPEN = "open:";
    private static final String SETUP = "setup";
    private static final String ANDROID_AUTO = "com.google.android.projection.gearhead";
    private static final long COOLDOWN_MS = 15_000;
    private static final long MESSAGE_MS = 6_000;
    private static final int PICTURE_PX = 320;

    /** The running copy, so changes on the phone reach the car straight away. */
    private static CarService running;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private MediaSession session;
    /** New after every tap and restart, so an old or replayed tap cannot open a door. */
    private final Map<String, WidgetHolder.Door> openIds = new LinkedHashMap<>();
    /** The last item tapped, to recognise the same tap arriving twice. */
    private String usedId;
    private WidgetHolder.Door usedDoor;
    /** When each door was last sent. Separate, so a gate and a garage can follow quickly. */
    private final Map<String, Long> lastSent = new HashMap<>();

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
        showName("Door Button");
        showIdle();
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

    /** Shows changed doors or names in the car without reconnecting. */
    static void refresh() {
        if (running != null) {
            running.renewIds();
        }
    }

    private void renewIds() {
        openIds.clear();
        for (WidgetHolder.Door door : WidgetHolder.get(this).doors()) {
            openIds.put(OPEN + UUID.randomUUID(), door);
        }
        notifyChildrenChanged(TAB); // Gives the list fresh items.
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
        if (!trusted(clientPackage)) {
            log("Car: turned away " + clientPackage);
            return null;
        }
        log("Car: connected to " + clientPackage);
        return new BrowserRoot(ROOT, null);
    }

    /** Only Android Auto and this app's own car check may see the doors. */
    private boolean trusted(String client) {
        return ANDROID_AUTO.equals(client) || getPackageName().equals(client);
    }

    @Override
    public void onLoadChildren(String parentId, Result<List<MediaItem>> result) {
        List<MediaItem> items = new ArrayList<>();
        // The framework only checks the root at connection time, so check the caller here too.
        boolean trusted = trusted(getCurrentBrowserInfo().getPackageName());
        if (trusted && ROOT.equals(parentId)) {
            // Android Auto shows this level as a tab, which it may open by itself.
            items.add(new MediaItem(new MediaDescription.Builder()
                    .setMediaId(TAB)
                    .setTitle("Doors")
                    .build(), MediaItem.FLAG_BROWSABLE));
        } else if (trusted && TAB.equals(parentId)) {
            openIds.forEach((id, door) -> {
                String problem = WidgetHolder.get(this).problem(door);
                items.add(button(id, door.title, problem == null ? "Ready" : problem));
            });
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
                .setIconBitmap(picture(R.drawable.ic_open))
                .build(), MediaItem.FLAG_PLAYABLE);
    }

    /** Drawn here because Android Auto turns icons it loads by address into plain white. */
    private Bitmap picture(int drawable) {
        Drawable icon = getDrawable(drawable);
        Bitmap bitmap = Bitmap.createBitmap(PICTURE_PX, PICTURE_PX, Bitmap.Config.ARGB_8888);
        icon.setBounds(0, 0, PICTURE_PX, PICTURE_PX);
        icon.draw(new Canvas(bitmap));
        return bitmap;
    }

    private void tapped(String mediaId) {
        if (SETUP.equals(mediaId)) {
            showError("Door Button", "Finish setup on the phone.");
            return;
        }
        WidgetHolder.Door door = openIds.get(mediaId);
        boolean current = door != null;
        if (current) {
            usedId = mediaId;
            usedDoor = door;
        } else if (mediaId != null && mediaId.equals(usedId)) {
            door = usedDoor;
        }
        renewIds();
        if (door != null && justSent(door)) {
            log("Car: ignored repeat request for " + door.title);
            showError(door.title, "Already sent. Wait a few seconds.");
        } else if (current) {
            openDoor(door);
        } else {
            log("Car: refused, out-of-date item");
            showError("Door Button", "Go back and tap the button again.");
        }
    }

    private boolean justSent(WidgetHolder.Door door) {
        Long sent = lastSent.get(door.key());
        return sent != null && SystemClock.elapsedRealtime() - sent < COOLDOWN_MS;
    }

    private void openDoor(WidgetHolder.Door door) {
        // Keeps the phone awake long enough for ButterflyMX to take over. Times out by itself.
        getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "doorbutton:car").acquire(15_000);
        if (WidgetHolder.get(this).press(door, "Car tap")) {
            // Only now, so a failed tap can be retried.
            lastSent.put(door.key(), SystemClock.elapsedRealtime());
            // Only means the request was sent: the door itself cannot be seen from here.
            showSent(door);
        } else {
            showError(door.title, "Not sent. Use the ButterflyMX app.");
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
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, picture(R.drawable.ic_sent))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, -1)
                .build());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(0)
                .setState(PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0)
                .build());
        clearSoon();
    }

    /** Clears the message, so reopening the app shows the doors again. */
    private void clearSoon() {
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(() -> {
            session.setMetadata(null);
            showIdle();
        }, MESSAGE_MS);
    }

    private void log(String message) {
        WidgetHolder.get(this).log(message);
    }

    private void showName(String title) {
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .build());
    }

    private void showIdle() {
        session.setPlaybackState(tappable(PlaybackState.STATE_NONE).build());
    }

    private void showError(String title, String message) {
        showName(title);
        session.setPlaybackState(tappable(PlaybackState.STATE_ERROR)
                .setErrorMessage(message).build());
        clearSoon();
    }

    private static PlaybackState.Builder tappable(int state) {
        return new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY_FROM_MEDIA_ID)
                .setState(state, 0, 0);
    }
}
