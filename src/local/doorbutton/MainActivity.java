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
import android.view.Gravity;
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
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

public class MainActivity extends Activity {
    private static final int REQUEST_BIND = 1;
    private static final int REQUEST_CONFIGURE = 2;

    private WidgetHolder holder;
    private LinearLayout widgetList;
    private LinearLayout doorList;
    private TextView logView;
    private MediaBrowser browser;
    private boolean allowTaps;
    private int pendingId = AppWidgetManager.INVALID_APPWIDGET_ID;

    /** Swallows touches on the widget unless direct taps have been switched on. */
    private final class GuardedFrame extends FrameLayout {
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

        root.addView(button("1. Add a ButterflyMX widget", v -> pickWidget()));
        TextView hint = new TextView(this);
        hint.setText("If a widget only offers one door, add another widget for each door.");
        root.addView(hint);
        widgetList = new LinearLayout(this);
        widgetList.setOrientation(LinearLayout.VERTICAL);
        root.addView(widgetList);

        CheckBox direct = new CheckBox(this);
        direct.setText("Let me tap the widgets directly (this can open a door)");
        direct.setOnCheckedChangeListener((b, on) -> allowTaps = on);
        root.addView(direct);

        root.addView(button("2. Choose the buttons (up to " + WidgetHolder.MAX_DOORS + ")",
                v -> chooseButtons()));
        TextView heading = new TextView(this);
        heading.setText("3. Name them for the car, most used first:");
        root.addView(heading);
        doorList = new LinearLayout(this);
        doorList.setOrientation(LinearLayout.VERTICAL);
        root.addView(doorList);
        root.addView(button("4. Unlocked test: OPENS A DOOR", v -> pickDoor(door -> confirm(door,
                "The door will open as soon as you tap Open.",
                () -> holder.press(door, "Unlocked test")))));
        root.addView(button("5. Locked test: OPENS A DOOR", v -> pickDoor(door -> confirm(door,
                "After you tap Open, lock the phone. The door will be triggered "
                        + LockedTestService.DELAY_SECONDS + " seconds later.",
                () -> startForegroundService(new Intent(this, LockedTestService.class)
                        .setAction(LockedTestService.ACTION_START)
                        .putExtra(LockedTestService.EXTRA_DOOR, door.key()))))));
        root.addView(button("Cancel locked test", v ->
                startService(new Intent(this, LockedTestService.class)
                        .setAction(LockedTestService.ACTION_CANCEL))));
        root.addView(button("Check car setup (does not open a door)", v -> checkCar()));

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

    /** Walks the same menu Android Auto shows, without tapping a door. */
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

    /** The log can be off the bottom of the screen, so show the message as well. */
    private void tell(String message) {
        holder.log(message);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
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
        showWidgets();
        showDoors();
        logView.setText(holder.logText());
    }

    private void pickWidget() {
        if (holder.widgets().size() >= WidgetHolder.MAX_DOORS) {
            tell("You can add up to " + WidgetHolder.MAX_DOORS + " widgets");
            return;
        }
        List<AppWidgetProviderInfo> providers = holder.manager.getInstalledProvidersForPackage(
                WidgetHolder.BUTTERFLY, Process.myUserHandle());
        if (providers.isEmpty()) {
            tell("No ButterflyMX widgets found. Is the ButterflyMX app installed?");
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
        holder.addWidget(pendingId);
        pendingId = AppWidgetManager.INVALID_APPWIDGET_ID;
        holder.log("Widget added");
        changed();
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

    private void showWidgets() {
        clearWidgets();
        for (int id : holder.widgets()) {
            AppWidgetHostView view = holder.obtainView(id);
            GuardedFrame frame = new GuardedFrame(this);
            frame.setBackgroundColor(0xFFE0E0E0);
            if (view != null) {
                if (view.getParent() != null) {
                    ((ViewGroup) view.getParent()).removeView(view);
                }
                frame.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                holder.applySize(view);
            }
            widgetList.addView(frame, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(WidgetHolder.HEIGHT_DP)));
            widgetList.addView(button("Remove this widget", v -> {
                holder.removeWidget(id);
                changed();
            }));
        }
    }

    /** Lets go of the widgets' views, which outlive this screen. */
    private void clearWidgets() {
        for (int i = 0; i < widgetList.getChildCount(); i++) {
            if (widgetList.getChildAt(i) instanceof GuardedFrame) {
                ((GuardedFrame) widgetList.getChildAt(i)).removeAllViews();
            }
        }
        widgetList.removeAllViews();
    }

    private void showDoors() {
        doorList.removeAllViews();
        List<WidgetHolder.Door> doors = holder.doors();
        if (doors.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("No buttons chosen yet");
            doorList.addView(none);
        }
        for (int i = 0; i < doors.size(); i++) {
            int index = i;
            LinearLayout row = new LinearLayout(this);
            row.setBaselineAligned(false); // Otherwise the second line of text is cut off.
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = new TextView(this);
            name.setText(doors.get(i).title + "\nin the widget: "
                    + WidgetHolder.name(doors.get(i).label));
            row.addView(name, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            if (i > 0) {
                row.addView(button("Move up", v -> {
                    holder.moveUp(index);
                    changed();
                }));
            }
            row.addView(button("Rename", v -> rename(index)));
            doorList.addView(row);
        }
    }

    /** Updates this screen and the car. */
    private void changed() {
        refresh();
        CarService.refresh();
    }

    private void chooseButtons() {
        List<WidgetHolder.Target> targets = holder.findTargets();
        if (targets.isEmpty()) {
            tell("No pressable buttons found in the widget");
            return;
        }
        List<WidgetHolder.Door> doors = holder.doors();
        for (WidgetHolder.Door door : doors) {
            // Otherwise saving now would drop a door whose widget has not loaded yet.
            if (targets.stream().noneMatch(target -> target.widget == door.widget
                    && (!target.wholeWidget() || door.isFor(target)))) {
                tell("The widget for " + door.title + " is still loading. Try again shortly.");
                return;
            }
        }
        // Android often makes the whole widget pressable too, so list that last.
        targets.sort(Comparator.comparing(WidgetHolder.Target::wholeWidget));
        List<Integer> widgets = holder.widgets();
        String[] names = new String[targets.size()];
        boolean[] on = new boolean[targets.size()];
        for (int i = 0; i < names.length; i++) {
            WidgetHolder.Target target = targets.get(i);
            names[i] = target.wholeWidget()
                    ? "The whole widget (usually only opens ButterflyMX)"
                    : (i + 1) + ". " + WidgetHolder.name(target.label);
            if (widgets.size() > 1) {
                names[i] += ", widget " + (widgets.indexOf(target.widget) + 1);
            }
            on[i] = doors.stream().anyMatch(door -> door.isFor(target));
        }
        new AlertDialog.Builder(this)
                .setTitle(targets.get(0).wholeWidget()
                        ? "Only one choice. If the widget is still loading, cancel and try again."
                        : "Which buttons do you want in the car?")
                .setMultiChoiceItems(names, on, (d, which, checked) -> {
                    int count = 0;
                    for (boolean b : on) {
                        count += b ? 1 : 0;
                    }
                    if (count > WidgetHolder.MAX_DOORS) {
                        on[which] = false;
                        ((AlertDialog) d).getListView().setItemChecked(which, false);
                        tell("You can choose up to " + WidgetHolder.MAX_DOORS);
                    }
                })
                .setPositiveButton("Save", (d, w) -> {
                    List<WidgetHolder.Target> picked = new ArrayList<>();
                    for (int i = 0; i < on.length; i++) {
                        if (on[i]) {
                            picked.add(targets.get(i));
                        }
                    }
                    holder.choose(picked);
                    changed();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void rename(int index) {
        EditText box = new EditText(this);
        box.setSingleLine(true);
        box.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        box.setFilters(new InputFilter[] {new InputFilter.LengthFilter(WidgetHolder.MAX_TITLE)});
        box.setText(holder.doors().get(index).title);
        box.selectAll();
        FrameLayout padded = new FrameLayout(this);
        padded.setPadding(dp(20), dp(8), dp(20), 0);
        padded.addView(box);
        new AlertDialog.Builder(this)
                .setTitle("Name shown in the car")
                .setView(padded)
                .setPositiveButton("Save", (d, w) -> {
                    holder.rename(index, box.getText().toString());
                    changed();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Asks which door to test, unless there is only one. */
    private void pickDoor(Consumer<WidgetHolder.Door> then) {
        List<WidgetHolder.Door> doors = holder.doors();
        if (doors.isEmpty()) {
            tell("Choose a button first");
        } else if (doors.size() == 1) {
            then.accept(doors.get(0));
        } else {
            String[] names = new String[doors.size()];
            for (int i = 0; i < names.length; i++) {
                names[i] = doors.get(i).title;
            }
            new AlertDialog.Builder(this)
                    .setTitle("Which door?")
                    .setItems(names, (d, which) -> then.accept(doors.get(which)))
                    .show();
        }
    }

    private void confirm(WidgetHolder.Door door, String message, Runnable action) {
        new AlertDialog.Builder(this)
                .setTitle("Open " + WidgetHolder.name(door.title) + "?")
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
        clearWidgets();
        super.onDestroy();
    }
}
