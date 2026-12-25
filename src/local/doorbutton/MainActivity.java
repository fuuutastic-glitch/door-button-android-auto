package local.doorbutton;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ComponentName;
import android.content.Intent;
import android.media.browse.MediaBrowser;
import android.os.Bundle;
import android.os.Process;
import android.text.InputFilter;
import android.text.InputType;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Comparator;
import java.util.List;

public class MainActivity extends Activity {
    private static final int REQUEST_BIND = 1;
    private static final int REQUEST_CONFIGURE = 2;

    private WidgetHolder holder;
    private GuardedFrame frame;
    private TextView chosen;
    private TextView carName;
    private TextView logView;
    private MediaBrowser browser;
    private int pendingId = AppWidgetManager.INVALID_APPWIDGET_ID;

    /** Swallows touches on the widget unless direct taps have been switched on. */
    private static final class GuardedFrame extends FrameLayout {
        boolean allowTaps;

        GuardedFrame(Activity activity) {
            super(activity);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent event) {
            return !allowTaps;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            return true;
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        holder = WidgetHolder.get(this);
        if (state != null) {
            pendingId = state.getInt("pendingId", AppWidgetManager.INVALID_APPWIDGET_ID);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(16));

        root.addView(button("1. Add ButterflyMX widget", v -> pickWidget()));
        frame = new GuardedFrame(this);
        frame.setBackgroundColor(0xFFE0E0E0);
        root.addView(frame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(WidgetHolder.HEIGHT_DP)));

        CheckBox direct = new CheckBox(this);
        direct.setText("Let me tap the widget directly (this can open a door)");
        direct.setOnCheckedChangeListener((b, on) -> frame.allowTaps = on);
        root.addView(direct);

        root.addView(button("2. Choose the button to press", v -> chooseButton()));
        chosen = new TextView(this);
        root.addView(chosen);
        root.addView(button("3. Name it for the car", v -> rename()));
        carName = new TextView(this);
        root.addView(carName);
        root.addView(button("4. Unlocked test: OPENS THE DOOR", v -> confirm(
                "The door will open as soon as you tap Open.",
                () -> holder.press("Unlocked test"))));
        root.addView(button("5. Locked test: OPENS THE DOOR", v -> confirm(
                "After you tap Open, lock the phone. The door will be triggered "
                        + LockedTestService.DELAY_SECONDS + " seconds later.",
                () -> startForegroundService(new Intent(this, LockedTestService.class)
                        .setAction(LockedTestService.ACTION_START)))));
        root.addView(button("Cancel locked test", v ->
                stopServiceWithLog()));
        root.addView(button("Check car setup (does not open the door)", v -> checkCar()));
        root.addView(button("Remove widget", v -> {
            holder.removeWidget();
            refresh();
            CarService.refresh();
        }));

        logView = new TextView(this);
        logView.setTextIsSelectable(true);
        root.addView(logView);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

        holder.onLog = () -> logView.setText(holder.logText());
        requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 0);
        refresh();
    }

    /** Walks the same menu Android Auto shows, without tapping the button. */
    private void checkCar() {
        if (browser != null) {
            browser.disconnect();
        }
        browser = new MediaBrowser(this, new ComponentName(this, CarService.class),
                new MediaBrowser.ConnectionCallback() {
                    @Override
                    public void onConnected() {
                        for (String level : new String[] {
                                browser.getRoot(), CarService.TAB}) {
                            browser.subscribe(level, new MediaBrowser.SubscriptionCallback() {
                                @Override
                                public void onChildrenLoaded(String parent,
                                        List<MediaBrowser.MediaItem> items) {
                                    for (MediaBrowser.MediaItem item : items) {
                                        holder.log("Car check: " + item.getDescription().getTitle()
                                                + " / " + item.getDescription().getSubtitle()
                                                + (item.getDescription().getIconBitmap() == null
                                                        ? "" : " / icon ok"));
                                    }
                                }
                            });
                        }
                    }

                    @Override
                    public void onConnectionFailed() {
                        holder.log("Car check: could not connect");
                    }
                }, null);
        browser.connect();
    }

    private void stopServiceWithLog() {
        if (stopService(new Intent(this, LockedTestService.class))) {
            holder.log("Locked test: cancelled");
        }
    }

    private Button button(String text, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(listener);
        return b;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void refresh() {
        frame.removeAllViews();
        AppWidgetHostView view = holder.obtainView();
        if (view != null) {
            if (view.getParent() != null) {
                ((ViewGroup) view.getParent()).removeView(view);
            }
            frame.addView(view, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            holder.applySize();
        }
        chosen.setText("Chosen button: " + holder.chosenName());
        carName.setText("Name in the car: " + holder.title());
        logView.setText(holder.logText());
    }

    private void pickWidget() {
        List<AppWidgetProviderInfo> providers = holder.manager.getInstalledProvidersForPackage(
                WidgetHolder.BUTTERFLY, Process.myUserHandle());
        if (providers.isEmpty()) {
            holder.log("No ButterflyMX widgets found. Is the ButterflyMX app installed?");
            return;
        }
        String[] names = new String[providers.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = widgetName(providers.get(i));
        }
        new AlertDialog.Builder(this)
                .setTitle("Which ButterflyMX widget?")
                .setItems(names, (d, which) -> bind(providers.get(which)))
                .show();
    }

    /** The class name tells apart widgets with the same name. */
    private String widgetName(AppWidgetProviderInfo p) {
        String type = p.provider.getShortClassName();
        return p.loadLabel(getPackageManager())
                + " (" + type.substring(type.lastIndexOf('.') + 1) + ")";
    }

    private void bind(AppWidgetProviderInfo provider) {
        pendingId = holder.host.allocateAppWidgetId();
        if (holder.manager.bindAppWidgetIdIfAllowed(pendingId, provider.provider)) {
            configure();
        } else {
            // Android asks the user whether this app may show widgets.
            startActivityForResult(new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pendingId)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider.provider),
                    REQUEST_BIND);
        }
    }

    private void configure() {
        AppWidgetProviderInfo info = holder.manager.getAppWidgetInfo(pendingId);
        if (info != null && info.configure != null) {
            try {
                holder.host.startAppWidgetConfigureActivityForResult(
                        this, pendingId, 0, REQUEST_CONFIGURE, null);
                return;
            } catch (RuntimeException e) {
                holder.log("Widget setup screen did not open: " + e);
            }
        }
        finishAdding();
    }

    private void finishAdding() {
        holder.saveWidget(pendingId);
        pendingId = AppWidgetManager.INVALID_APPWIDGET_ID;
        holder.log("Widget added");
        refresh();
        CarService.refresh();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (pendingId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            return;
        }
        if (result != RESULT_OK) {
            holder.host.deleteAppWidgetId(pendingId);
            pendingId = AppWidgetManager.INVALID_APPWIDGET_ID;
            holder.log(request == REQUEST_BIND
                    ? "Widget permission not granted" : "Widget setup was cancelled");
        } else if (request == REQUEST_BIND) {
            configure();
        } else if (request == REQUEST_CONFIGURE) {
            finishAdding();
        }
    }

    private void chooseButton() {
        List<WidgetHolder.Target> targets = holder.findTargets();
        if (targets.isEmpty()) {
            holder.log("No pressable buttons found in the widget");
            return;
        }
        // Android often makes the whole widget pressable too, so list that last.
        targets.sort(Comparator.comparing(WidgetHolder.Target::wholeWidget));
        String[] names = new String[targets.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = targets.get(i).wholeWidget()
                    ? "The whole widget (usually only opens ButterflyMX)"
                    : (i + 1) + ". " + WidgetHolder.name(targets.get(i).label);
        }
        new AlertDialog.Builder(this)
                .setTitle("Which button opens the door?")
                .setItems(names, (d, which) -> {
                    holder.choose(targets.get(which));
                    refresh();
                    CarService.refresh();
                })
                .show();
    }

    private void rename() {
        EditText box = new EditText(this);
        box.setSingleLine(true);
        box.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        box.setFilters(new InputFilter[] {new InputFilter.LengthFilter(WidgetHolder.MAX_TITLE)});
        box.setText(holder.title());
        box.selectAll();
        FrameLayout padded = new FrameLayout(this);
        padded.setPadding(dp(20), dp(8), dp(20), 0);
        padded.addView(box);
        new AlertDialog.Builder(this)
                .setTitle("Name shown in the car")
                .setView(padded)
                .setPositiveButton("Save", (d, w) -> {
                    holder.rename(box.getText().toString());
                    refresh();
                    CarService.refresh();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirm(String message, Runnable action) {
        if (!holder.hasChoice()) {
            holder.log("Choose the button first");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Open " + holder.chosenName() + "?")
                .setMessage("Only continue if you can see the door and it is clear.\n\n" + message)
                .setPositiveButton("Open", (d, w) -> action.run())
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("pendingId", pendingId);
    }

    @Override
    protected void onDestroy() {
        if (browser != null) {
            browser.disconnect();
        }
        holder.onLog = null;
        frame.removeAllViews();
        super.onDestroy();
    }
}
