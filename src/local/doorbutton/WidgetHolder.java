package local.doorbutton;

import android.app.KeyguardManager;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Log;
import android.util.SizeF;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Holds the ButterflyMX widgets, and is the only place that can press them. */
final class WidgetHolder {
    private static final String TAG = "DoorButton";
    static final String BUTTERFLY = "com.butterflymx.butterflymx";
    static final String DEFAULT_TITLE = "Open Garage";
    static final int MAX_TITLE = 40;
    /** Few enough to pick from at a glance while driving. */
    static final int MAX_DOORS = 4;
    static final int HEIGHT_DP = 220;
    private static final int HOST_ID = 7301;

    /** A pressable part of the widget, identified by position and label. */
    static final class Target {
        final int widget;
        final View view;
        final String path;
        final String label;

        Target(int widget, View view, String path, String label) {
            this.widget = widget;
            this.view = view;
            this.path = path;
            this.label = label;
        }

        /** The widget's outermost layer, which Android itself sets to open the widget's app. */
        boolean wholeWidget() {
            return path.equals("0/0");
        }
    }

    /** A button the user chose, with its name in the car. */
    static final class Door {
        final int widget;
        final String path;
        final String label;
        final String title;

        Door(int widget, String path, String label, String title) {
            this.widget = widget;
            this.path = path;
            this.label = label;
            this.title = title;
        }

        boolean isFor(Target target) {
            return key().equals(target.widget + ":" + target.path) && label.equals(target.label);
        }

        /** Says which button this is. The same path can exist in several widgets. */
        String key() {
            return widget + ":" + path;
        }
    }

    private static WidgetHolder instance;

    static WidgetHolder get(Context context) {
        if (instance == null) {
            instance = new WidgetHolder(context.getApplicationContext());
        }
        return instance;
    }

    final AppWidgetHost host;
    final AppWidgetManager manager;
    private final Map<Integer, AppWidgetHostView> views = new HashMap<>();
    Runnable onLog;

    private final Context app;
    private final SharedPreferences prefs;
    private final StringBuilder log = new StringBuilder();

    private WidgetHolder(Context app) {
        this.app = app;
        manager = AppWidgetManager.getInstance(app);
        host = new AppWidgetHost(app, HOST_ID);
        prefs = app.getSharedPreferences("door", Context.MODE_PRIVATE);
        // Kept listening while the process lives, so updates still arrive when locked.
        host.startListening();
    }

    /** The chosen buttons, in the order the car shows them. */
    List<Door> doors() {
        List<Door> out = new ArrayList<>();
        String saved = prefs.getString("doors", null);
        if (saved == null) {
            if (prefs.contains("path")) { // Set up with the first build, which had one button.
                out.add(new Door(firstWidget(), prefs.getString("path", ""),
                        prefs.getString("label", ""), prefs.getString("title", DEFAULT_TITLE)));
            }
            return out;
        }
        try {
            JSONArray list = new JSONArray(saved);
            for (int i = 0; i < list.length(); i++) {
                JSONObject door = list.getJSONObject(i);
                out.add(new Door(door.optInt("widget", firstWidget()), door.getString("path"),
                        door.getString("label"), door.getString("title")));
            }
        } catch (JSONException e) {
            log("Saved buttons could not be read. Choose them again.");
            out.clear();
        }
        return out;
    }

    private void saveDoors(List<Door> doors) {
        JSONArray list = new JSONArray();
        try {
            for (Door door : doors) {
                list.put(new JSONObject().put("widget", door.widget).put("path", door.path)
                        .put("label", door.label).put("title", door.title));
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e); // Cannot happen: every value is plain.
        }
        prefs.edit().putString("doors", list.toString())
                .remove("path").remove("label").remove("title").apply();
    }

    /** Keeps the names and order of buttons that stay chosen, and adds new ones at the end. */
    void choose(List<Target> targets) {
        List<Target> added = new ArrayList<>(targets);
        List<Door> doors = new ArrayList<>();
        for (Door door : doors()) {
            if (added.removeIf(door::isFor)) {
                doors.add(door);
            }
        }
        for (Target target : added) {
            doors.add(new Door(target.widget, target.path, target.label,
                    cleanTitle(target.label, "Door")));
        }
        saveDoors(doors);
        log("Chosen buttons: " + doors.size());
    }

    /** Saves a new name. A blank one goes back to the name in the widget. */
    void rename(int index, String title) {
        List<Door> doors = doors();
        Door old = doors.get(index);
        String name = cleanTitle(title, cleanTitle(old.label, "Door"));
        doors.set(index, new Door(old.widget, old.path, old.label, name));
        saveDoors(doors);
        log("Name in the car: " + name);
    }

    void moveUp(int index) {
        List<Door> doors = doors();
        Collections.swap(doors, index, index - 1);
        saveDoors(doors);
    }

    private static String cleanTitle(String title, String fallback) {
        String clean = title.replaceAll("\\s+", " ").trim();
        return clean.isEmpty() ? fallback
                : clean.substring(0, Math.min(clean.length(), MAX_TITLE)).trim();
    }

    /** The widgets added so far, oldest first. */
    List<Integer> widgets() {
        List<Integer> out = new ArrayList<>();
        for (String id : prefs.getString("widgets", "").split(",")) {
            if (!id.isEmpty()) {
                out.add(Integer.parseInt(id));
            }
        }
        // Earlier builds held a single widget.
        int only = prefs.getInt("widgetId", AppWidgetManager.INVALID_APPWIDGET_ID);
        if (out.isEmpty() && only != AppWidgetManager.INVALID_APPWIDGET_ID) {
            out.add(only);
        }
        return out;
    }

    private int firstWidget() {
        List<Integer> ids = widgets();
        return ids.isEmpty() ? AppWidgetManager.INVALID_APPWIDGET_ID : ids.get(0);
    }

    private void saveWidgets(List<Integer> ids) {
        List<Door> doors = doors(); // Read first: doors from earlier builds rely on the old id.
        StringBuilder text = new StringBuilder();
        for (int id : ids) {
            text.append(id).append(',');
        }
        prefs.edit().putString("widgets", text.toString()).remove("widgetId").apply();
        doors.removeIf(door -> !ids.contains(door.widget));
        saveDoors(doors);
    }

    void addWidget(int id) {
        List<Integer> ids = widgets();
        ids.add(id);
        saveWidgets(ids);
    }

    /** Removes a widget and the buttons that came from it. */
    void removeWidget(int id) {
        host.deleteAppWidgetId(id);
        views.remove(id);
        List<Integer> ids = widgets();
        ids.remove(Integer.valueOf(id));
        saveWidgets(ids);
    }

    AppWidgetHostView obtainView(int id) {
        AppWidgetHostView view = views.get(id);
        if (view == null) {
            AppWidgetProviderInfo info = manager.getAppWidgetInfo(id);
            if (info != null) {
                view = host.createView(app, id, info);
                views.put(id, view);
            }
        }
        return view;
    }

    /** Asks for the same widget size on the phone and in the car, so the layout matches. */
    void applySize(AppWidgetHostView view) {
        view.updateAppWidgetSize(new Bundle(),
                Collections.singletonList(new SizeF(widthDp(), HEIGHT_DP)));
    }

    private int widthDp() {
        return app.getResources().getConfiguration().screenWidthDp - 32;
    }

    /** Gets a widget ready when the phone screen is not showing it. */
    private void prepare(int id) {
        AppWidgetHostView view = obtainView(id);
        if (view == null || view.isAttachedToWindow()) {
            return;
        }
        applySize(view);
        float density = app.getResources().getDisplayMetrics().density;
        int width = Math.round(widthDp() * density);
        int height = Math.round(HEIGHT_DP * density);
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
    }

    /** Says why a chosen button cannot be pressed, or returns null if it can. */
    String problem(Door door) {
        return problemWith(door, find(door));
    }

    private static String problemWith(Door door, Target target) {
        if (target == null) {
            return "Button not found";
        }
        return target.label.equals(door.label) ? null : "Button has changed, choose it again";
    }

    private Target find(Door door) {
        prepare(door.widget);
        for (Target target : findTargets()) {
            if (target.widget == door.widget && target.path.equals(door.path)) {
                return target;
            }
        }
        return null;
    }

    List<Target> findTargets() {
        List<Target> out = new ArrayList<>();
        for (int id : widgets()) {
            AppWidgetHostView view = obtainView(id);
            if (view != null) {
                collect(id, view, "0", out);
            }
        }
        return out;
    }

    private static void collect(int widget, View v, String path, List<Target> out) {
        if (v.getVisibility() != View.VISIBLE) {
            return;
        }
        if (v.hasOnClickListeners() && v.isEnabled()) {
            StringBuilder text = new StringBuilder();
            describe(v, text);
            out.add(new Target(widget, v, path, text.toString().trim()));
        }
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                collect(widget, group.getChildAt(i), path + "/" + i, out);
            }
        }
    }

    private static void describe(View v, StringBuilder text) {
        if (v.getVisibility() != View.VISIBLE) {
            return;
        }
        if (v.getContentDescription() != null) {
            text.append(v.getContentDescription()).append(' ');
        }
        if (v instanceof TextView) {
            text.append(((TextView) v).getText()).append(' ');
        }
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                describe(group.getChildAt(i), text);
            }
        }
    }

    static String name(String label) {
        return label.isEmpty() ? "(no label)" : "\"" + label + "\"";
    }

    boolean isLocked() {
        return app.getSystemService(KeyguardManager.class).isDeviceLocked();
    }

    /**
     * Presses one chosen button once. Refuses if the widget no longer matches what was
     * chosen, so that a changed layout cannot open a different door.
     */
    boolean press(Door door, String reason) {
        Target target = find(door);
        String problem = problemWith(door, target);
        if (problem != null) {
            log(reason + ": refused " + name(door.title) + ". " + problem);
            return false;
        }
        boolean handled = target.view.performClick();
        log(reason + ": pressed " + name(door.title) + ", locked=" + isLocked()
                + ", handled=" + handled);
        return handled;
    }

    void log(String message) {
        Log.i(TAG, message);
        String time = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        log.insert(0, time + "  " + message + "\n");
        if (onLog != null) {
            onLog.run();
        }
    }

    String logText() {
        return log.toString();
    }
}
