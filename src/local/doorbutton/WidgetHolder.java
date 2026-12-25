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

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Holds the one ButterflyMX widget, and is the only place that can press it. */
final class WidgetHolder {
    static final String TAG = "DoorButton";
    static final String BUTTERFLY = "com.butterflymx.butterflymx";
    static final String DEFAULT_TITLE = "Open Garage";
    static final int MAX_TITLE = 40;
    static final int HEIGHT_DP = 220;
    private static final int HOST_ID = 7301;

    /** A pressable part of the widget, identified by position and label. */
    static final class Target {
        final View view;
        final String path;
        final String label;

        Target(View view, String path, String label) {
            this.view = view;
            this.path = path;
            this.label = label;
        }

        /** The widget's outermost layer, which Android itself sets to open the widget's app. */
        boolean wholeWidget() {
            return path.equals("0/0");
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
    AppWidgetHostView view;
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

    /** The name shown in the car. */
    String title() {
        return prefs.getString("title", DEFAULT_TITLE);
    }

    /** Saves a new name. A blank one goes back to the default. */
    void rename(String title) {
        String clean = title.replaceAll("\\s+", " ").trim();
        if (clean.isEmpty()) {
            prefs.edit().remove("title").apply();
        } else {
            prefs.edit().putString("title",
                    clean.substring(0, Math.min(clean.length(), MAX_TITLE))).apply();
        }
        log("Name in the car: " + title());
    }

    int widgetId() {
        return prefs.getInt("widgetId", AppWidgetManager.INVALID_APPWIDGET_ID);
    }

    void saveWidget(int id) {
        int old = widgetId();
        if (old != AppWidgetManager.INVALID_APPWIDGET_ID && old != id) {
            host.deleteAppWidgetId(old);
        }
        prefs.edit().remove("path").remove("label").putInt("widgetId", id).apply();
        view = null;
    }

    void removeWidget() {
        int old = widgetId();
        if (old != AppWidgetManager.INVALID_APPWIDGET_ID) {
            host.deleteAppWidgetId(old);
        }
        prefs.edit().remove("path").remove("label").remove("widgetId").apply();
        view = null;
    }

    AppWidgetHostView obtainView() {
        if (view == null) {
            int id = widgetId();
            AppWidgetProviderInfo info =
                    id == AppWidgetManager.INVALID_APPWIDGET_ID ? null : manager.getAppWidgetInfo(id);
            if (info != null) {
                view = host.createView(app, id, info);
            }
        }
        return view;
    }

    /** Asks for the same widget size on the phone and in the car, so the layout matches. */
    void applySize() {
        view.updateAppWidgetSize(new Bundle(),
                Collections.singletonList(new SizeF(widthDp(), HEIGHT_DP)));
    }

    private int widthDp() {
        return app.getResources().getConfiguration().screenWidthDp - 32;
    }

    /** Gets the widget ready when the phone screen is not showing it. */
    private void prepare() {
        if (obtainView() == null || view.isAttachedToWindow()) {
            return;
        }
        applySize();
        float density = app.getResources().getDisplayMetrics().density;
        int width = Math.round(widthDp() * density);
        int height = Math.round(HEIGHT_DP * density);
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
    }

    /** Says why the chosen button cannot be pressed, or returns null if it can. */
    String problem() {
        if (!hasChoice()) {
            return "Finish setup on the phone";
        }
        prepare();
        Target target = chosenTarget();
        if (target == null) {
            return "Button not found";
        }
        return target.label.equals(prefs.getString("label", ""))
                ? null : "Button has changed, choose it again";
    }

    private Target chosenTarget() {
        String path = prefs.getString("path", "");
        for (Target target : findTargets()) {
            if (target.path.equals(path)) {
                return target;
            }
        }
        return null;
    }

    List<Target> findTargets() {
        List<Target> out = new ArrayList<>();
        if (view != null) {
            collect(view, "0", out);
        }
        return out;
    }

    private static void collect(View v, String path, List<Target> out) {
        if (v.getVisibility() != View.VISIBLE) {
            return;
        }
        if (v.hasOnClickListeners() && v.isEnabled()) {
            StringBuilder text = new StringBuilder();
            describe(v, text);
            out.add(new Target(v, path, text.toString().trim()));
        }
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                collect(group.getChildAt(i), path + "/" + i, out);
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

    void choose(Target target) {
        prefs.edit().putString("path", target.path).putString("label", target.label).apply();
        log("Chosen button: " + name(target.label));
    }

    boolean hasChoice() {
        return prefs.contains("path");
    }

    String chosenName() {
        return hasChoice() ? name(prefs.getString("label", "")) : "none";
    }

    static String name(String label) {
        return label.isEmpty() ? "(no label)" : "\"" + label + "\"";
    }

    boolean isLocked() {
        return app.getSystemService(KeyguardManager.class).isDeviceLocked();
    }

    /**
     * Presses the chosen button once. Refuses if the widget no longer matches what was
     * chosen, so that a changed layout cannot open a different door.
     */
    boolean press(String reason) {
        String problem = problem();
        if (problem != null) {
            log(reason + ": refused. " + problem);
            return false;
        }
        Target target = chosenTarget();
        boolean handled = target.view.performClick();
        log(reason + ": pressed " + name(target.label) + ", locked=" + isLocked()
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
