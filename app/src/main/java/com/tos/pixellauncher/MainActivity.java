package com.tos.pixellauncher;

import android.app.Activity;
import android.app.ActivityOptions;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.Date;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.text.SimpleDateFormat;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import android.util.Xml;
import android.widget.ListView;
import org.xmlpull.v1.XmlPullParser;

/**
 * Lanceur d'applications inspiré du Pixel Launcher :
 * écran d'accueil + dock + barre de recherche en bas, tiroir d'applications
 * (balayage vers le haut), notifications (balayage vers le bas).
 * Code et visuels originaux, aucun élément Google.
 */
public class MainActivity extends Activity {

    private static final int MAX_DOCK = 4;
    private static final int MAX_HOME = 20;
    private static final int COLUMNS = 4;

    static class App {
        String label;
        ComponentName cn;
        Drawable icon;

        String key() {
            return cn.flattenToString();
        }
    }

    private PackageManager pm;
    private SharedPreferences prefs;
    private final List<App> apps = new ArrayList<>();
    private final Map<String, App> byKey = new HashMap<>();
    private final List<App> filtered = new ArrayList<>();
    private final List<String> homeKeys = new ArrayList<>();
    private final List<String> dockKeys = new ArrayList<>();

    private FrameLayout root;
    private LinearLayout homeLayer;
    private GridLayout homeGrid;
    private LinearLayout dock;
    private LinearLayout searchPill;
    private FrameLayout drawer;
    private LinearLayout drawerContent;
    private EditText drawerSearch;
    private GridView drawerGrid;
    private BaseAdapter drawerAdapter;

    private boolean drawerOpen = false;
    private boolean downAtTop = true;
    private int insetTop = 0;
    private int insetBottom = 0;

    private android.view.GestureDetector gestures;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private final BroadcastReceiver pkgReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            loadApps();
        }
    };

    // ------------------------------------------------------------------ cycle de vie

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pm = getPackageManager();
        prefs = getSharedPreferences("launcher", MODE_PRIVATE);

        Window w = getWindow();
        w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            w.setNavigationBarContrastEnforced(false);
        }

        buildUi();
        setupGestures();

        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        registerReceiver(pkgReceiver, f);

        loadApps();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try {
            unregisterReceiver(pkgReceiver);
        } catch (Exception ignored) {
        }
        io.shutdown();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (Intent.ACTION_MAIN.equals(intent.getAction())) {
            if (drawerOpen) closeDrawer();
            if (feedOpen) closeFeed();
        }
    }

    @Override
    public void onBackPressed() {
        if (drawerOpen) {
            closeDrawer();
        } else if (feedOpen) {
            closeFeed();
        }
        // Sur l'écran d'accueil, "retour" ne fait rien (comportement d'un lanceur)
    }

    // ------------------------------------------------------------------ interface

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void buildUi() {
        root = new FrameLayout(this);
        setContentView(root);
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            insetTop = ins.getSystemWindowInsetTop();
            insetBottom = ins.getSystemWindowInsetBottom();
            applyInsets();
            return ins;
        });

        // ---- couche d'accueil
        homeLayer = new LinearLayout(this);
        homeLayer.setOrientation(LinearLayout.VERTICAL);
        root.addView(homeLayer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // "En un coup d'œil" : la date
        TextClock glance = new TextClock(this);
        glance.setFormat12Hour("EEEE d MMMM");
        glance.setFormat24Hour("EEEE d MMMM");
        glance.setTextColor(Color.WHITE);
        glance.setTextSize(26);
        glance.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        glance.setShadowLayer(dp(3), 0, dp(1), 0x66000000);
        glance.setPadding(dp(24), dp(24), dp(24), dp(8));
        glance.setOnClickListener(v -> {
            try {
                Intent i = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception e) {
                try {
                    startActivity(new Intent(AlarmClock.ACTION_SHOW_ALARMS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception ignored) {
                }
            }
        });
        homeLayer.addView(glance, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // grille des icônes de l'accueil
        FrameLayout homeArea = new FrameLayout(this);
        homeGrid = new GridLayout(this);
        homeGrid.setColumnCount(COLUMNS);
        homeGrid.setPadding(dp(8), dp(8), dp(8), 0);
        homeArea.addView(homeGrid, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        homeLayer.addView(homeArea, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // dock
        dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER);
        dock.setPadding(dp(8), dp(4), dp(8), dp(4));
        homeLayer.addView(dock, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // barre de recherche
        searchPill = new LinearLayout(this);
        searchPill.setOrientation(LinearLayout.HORIZONTAL);
        searchPill.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(0xF2FFFFFF);
        pillBg.setCornerRadius(dp(28));
        searchPill.setBackground(pillBg);
        searchPill.setPadding(dp(18), 0, dp(18), 0);
        searchPill.setElevation(dp(2));

        ImageView sIcon = new ImageView(this);
        sIcon.setImageResource(R.drawable.ic_search);
        sIcon.setColorFilter(0xFF5F6368);
        searchPill.addView(sIcon, new LinearLayout.LayoutParams(dp(24), dp(24)));

        TextView hint = new TextView(this);
        hint.setText("Rechercher");
        hint.setTextColor(0xFF5F6368);
        hint.setTextSize(16);
        hint.setPadding(dp(14), 0, 0, 0);
        searchPill.addView(hint, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView mic = new ImageView(this);
        mic.setImageResource(R.drawable.ic_mic);
        mic.setColorFilter(0xFF5F6368);
        mic.setOnClickListener(v -> {
            try {
                startActivity(new Intent("android.speech.action.WEB_SEARCH")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) {
                openDrawer(true);
            }
        });
        searchPill.addView(mic, new LinearLayout.LayoutParams(dp(24), dp(24)));
        searchPill.setOnClickListener(v -> openDrawer(true));

        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        pillLp.setMargins(dp(16), dp(8), dp(16), dp(16));
        homeLayer.addView(searchPill, pillLp);

        // ---- tiroir d'applications
        drawer = new FrameLayout(this);
        GradientDrawable drawerBg = new GradientDrawable();
        drawerBg.setColor(0xF01F1F23);
        float r = dp(28);
        drawerBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        drawer.setBackground(drawerBg);
        drawer.setVisibility(View.GONE);
        drawer.setClickable(true);

        drawerContent = new LinearLayout(this);
        drawerContent.setOrientation(LinearLayout.VERTICAL);
        drawer.addView(drawerContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        drawerSearch = new EditText(this);
        drawerSearch.setHint("Rechercher des applications");
        drawerSearch.setHintTextColor(0xFFAAAAAA);
        drawerSearch.setTextColor(Color.WHITE);
        drawerSearch.setTextSize(16);
        drawerSearch.setSingleLine(true);
        drawerSearch.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        GradientDrawable sBg = new GradientDrawable();
        sBg.setColor(0xFF38383D);
        sBg.setCornerRadius(dp(26));
        drawerSearch.setBackground(sBg);
        Drawable lens = getDrawable(R.drawable.ic_search).mutate();
        lens.setTint(0xFFCCCCCC);
        drawerSearch.setCompoundDrawablesRelativeWithIntrinsicBounds(lens, null, null, null);
        drawerSearch.setCompoundDrawablePadding(dp(12));
        drawerSearch.setPadding(dp(18), 0, dp(18), 0);
        drawerSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                filterDrawer(s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        drawerSearch.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER;
            if (actionId == EditorInfo.IME_ACTION_SEARCH || enter) {
                if (!filtered.isEmpty()) {
                    launch(filtered.get(0), drawerSearch);
                }
                return true;
            }
            return false;
        });
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        sLp.setMargins(dp(16), dp(16), dp(16), dp(8));
        drawerContent.addView(drawerSearch, sLp);

        drawerGrid = new GridView(this);
        drawerGrid.setNumColumns(COLUMNS);
        drawerGrid.setVerticalSpacing(dp(12));
        drawerGrid.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        drawerGrid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        drawerGrid.setClipToPadding(false);
        drawerGrid.setPadding(dp(8), dp(8), dp(8), dp(24));
        drawerAdapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return filtered.size();
            }

            @Override
            public Object getItem(int position) {
                return filtered.get(position);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                return makeCell(filtered.get(position), true, true);
            }
        };
        drawerGrid.setAdapter(drawerAdapter);
        drawerContent.addView(drawerGrid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(drawer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        buildFeed();
        applyInsets();
    }

    private void applyInsets() {
        homeLayer.setPadding(dp(8), insetTop, dp(8), 0);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) searchPill.getLayoutParams();
        lp.bottomMargin = dp(16) + insetBottom;
        searchPill.setLayoutParams(lp);
        drawerContent.setPadding(0, insetTop > 0 ? insetTop / 2 : 0, 0, insetBottom);
        if (feedHeader != null) {
            feedHeader.setPadding(dp(20), insetTop + dp(16), dp(12), dp(8));
            feedList.setPadding(dp(12), dp(8), dp(12), dp(16) + insetBottom);
        }
    }

    // ------------------------------------------------------------------ cellules d'icônes

    private View makeCell(App a, boolean withLabel, boolean inDrawer) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(dp(2), dp(6), dp(2), dp(6));

        ImageView iv = new ImageView(this);
        Drawable.ConstantState cs = a.icon.getConstantState();
        iv.setImageDrawable(cs != null ? cs.newDrawable(getResources()) : a.icon);
        cell.addView(iv, new LinearLayout.LayoutParams(dp(54), dp(54)));

        if (withLabel) {
            TextView tv = new TextView(this);
            tv.setText(a.label);
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(11.5f);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(2), dp(4), dp(2), 0);
            if (!inDrawer) {
                tv.setShadowLayer(dp(3), 0, dp(1), 0x99000000);
            }
            cell.addView(tv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        cell.setOnClickListener(v -> launch(a, v));
        cell.setOnLongClickListener(v -> {
            showMenu(v, a);
            return true;
        });
        return cell;
    }

    private void refreshHome() {
        homeGrid.removeAllViews();
        for (String k : homeKeys) {
            App a = byKey.get(k);
            if (a == null) continue;
            View c = makeCell(a, true, false);
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED),
                    GridLayout.spec(GridLayout.UNDEFINED, GridLayout.FILL, 1f));
            lp.width = 0;
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.setMargins(0, dp(6), 0, dp(6));
            homeGrid.addView(c, lp);
        }

        dock.removeAllViews();
        for (String k : dockKeys) {
            App a = byKey.get(k);
            if (a == null) continue;
            View c = makeCell(a, false, false);
            dock.addView(c, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
    }

    // ------------------------------------------------------------------ chargement des applications

    private void loadApps() {
        io.execute(() -> {
            Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> ris = pm.queryIntentActivities(main, 0);
            final List<App> list = new ArrayList<>();
            for (ResolveInfo ri : ris) {
                if (ri.activityInfo.packageName.equals(getPackageName())) continue;
                App a = new App();
                a.label = String.valueOf(ri.loadLabel(pm));
                a.cn = new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
                a.icon = ri.loadIcon(pm);
                list.add(a);
            }
            final Collator col = Collator.getInstance();
            col.setStrength(Collator.PRIMARY);
            Collections.sort(list, new Comparator<App>() {
                @Override
                public int compare(App x, App y) {
                    return col.compare(x.label, y.label);
                }
            });
            ui.post(() -> onAppsLoaded(list));
        });
    }

    private void onAppsLoaded(List<App> list) {
        apps.clear();
        apps.addAll(list);
        byKey.clear();
        for (App a : apps) byKey.put(a.key(), a);

        if (!prefs.contains("home")) {
            applyDefaults();
        } else {
            readList("home", homeKeys);
            readList("dock", dockKeys);
            homeKeys.retainAll(byKey.keySet());
            dockKeys.retainAll(byKey.keySet());
        }
        refreshHome();
        filterDrawer(drawerSearch.getText().toString());
    }

    private void applyDefaults() {
        homeKeys.clear();
        dockKeys.clear();

        // dock : téléphone, messages, navigateur, appareil photo
        List<Intent> dockIntents = new ArrayList<>();
        dockIntents.add(new Intent(Intent.ACTION_DIAL));
        dockIntents.add(new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")));
        dockIntents.add(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER));
        dockIntents.add(new Intent(MediaStore.ACTION_IMAGE_CAPTURE));
        for (Intent i : dockIntents) {
            ResolveInfo ri = pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
            if (ri == null || ri.activityInfo == null) continue;
            App a = firstAppOfPackage(ri.activityInfo.packageName);
            if (a != null && !dockKeys.contains(a.key()) && dockKeys.size() < MAX_DOCK) {
                dockKeys.add(a.key());
            }
        }

        // accueil : applis courantes si présentes
        String[] common = {
                "com.android.vending", "com.android.chrome", "com.google.android.apps.maps",
                "com.google.android.apps.photos", "com.google.android.youtube",
                "com.google.android.gm", "com.google.android.calendar",
                "com.google.android.deskclock", "com.android.settings"
        };
        for (String p : common) {
            App a = firstAppOfPackage(p);
            if (a != null && !dockKeys.contains(a.key()) && !homeKeys.contains(a.key())) {
                homeKeys.add(a.key());
            }
        }
        saveLists();
    }

    private App firstAppOfPackage(String pkg) {
        for (App a : apps) {
            if (a.cn.getPackageName().equals(pkg)) return a;
        }
        return null;
    }

    private void readList(String name, List<String> out) {
        out.clear();
        String s = prefs.getString(name, "");
        if (s == null || s.isEmpty()) return;
        Collections.addAll(out, s.split(";"));
    }

    private void saveLists() {
        prefs.edit()
                .putString("home", TextUtils.join(";", homeKeys))
                .putString("dock", TextUtils.join(";", dockKeys))
                .apply();
    }

    // ------------------------------------------------------------------ tiroir

    private void filterDrawer(String query) {
        filtered.clear();
        String q = query.trim().toLowerCase(Locale.getDefault());
        for (App a : apps) {
            if (q.isEmpty() || a.label.toLowerCase(Locale.getDefault()).contains(q)) {
                filtered.add(a);
            }
        }
        drawerAdapter.notifyDataSetChanged();
    }

    private void openDrawer(boolean focusSearch) {
        if (drawerOpen) {
            if (focusSearch) showKeyboard();
            return;
        }
        drawerOpen = true;
        int h = root.getHeight() > 0 ? root.getHeight() : dp(800);
        drawer.setTranslationY(h);
        drawer.setVisibility(View.VISIBLE);
        drawer.animate().translationY(0).setDuration(300)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        homeLayer.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(300).start();
        if (focusSearch) {
            ui.postDelayed(this::showKeyboard, 200);
        }
    }

    private void closeDrawer() {
        if (!drawerOpen) return;
        drawerOpen = false;
        hideKeyboard();
        drawerSearch.setText("");
        drawerSearch.clearFocus();
        drawerGrid.setSelection(0);
        int h = root.getHeight() > 0 ? root.getHeight() : dp(800);
        drawer.animate().translationY(h).setDuration(240)
                .setInterpolator(new DecelerateInterpolator()).withEndAction(() -> {
                    if (!drawerOpen) drawer.setVisibility(View.GONE);
                }).start();
        homeLayer.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(240).start();
    }

    private void showKeyboard() {
        drawerSearch.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(drawerSearch, InputMethodManager.SHOW_IMPLICIT);
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(drawerSearch.getWindowToken(), 0);
    }

    private boolean drawerAtTop() {
        if (drawerGrid.getChildCount() == 0) return true;
        return drawerGrid.getFirstVisiblePosition() == 0
                && drawerGrid.getChildAt(0).getTop() >= drawerGrid.getPaddingTop();
    }

    // ------------------------------------------------------------------ gestes

    private void setupGestures() {
        gestures = new android.view.GestureDetector(this,
                new android.view.GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                        if (e1 == null || e2 == null) return false;
                        float dy = e2.getY() - e1.getY();
                        float dx = e2.getX() - e1.getX();
                        if (Math.abs(dx) > Math.abs(dy) * 1.5f) {
                            if (!drawerOpen && !feedOpen && dx > dp(80) && vx > 600) {
                                openFeed();
                                return true;
                            }
                            if (feedOpen && dx < -dp(80) && vx < -600) {
                                closeFeed();
                                return true;
                            }
                            return false;
                        }
                        if (Math.abs(dy) < Math.abs(dx) * 1.5f) return false;
                        if (feedOpen) return false;
                        if (!drawerOpen && dy < -dp(80) && vy < -600) {
                            openDrawer(false);
                            return true;
                        }
                        if (!drawerOpen && dy > dp(80) && vy > 600) {
                            expandNotifications();
                            return true;
                        }
                        if (drawerOpen && dy > dp(80) && vy > 600 && downAtTop) {
                            closeDrawer();
                            return true;
                        }
                        return false;
                    }
                });
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downAtTop = drawerOpen && drawerAtTop();
        }
        gestures.onTouchEvent(ev);
        return super.dispatchTouchEvent(ev);
    }

    private void expandNotifications() {
        try {
            Object sbs = getSystemService("statusbar");
            Class<?> c = Class.forName("android.app.StatusBarManager");
            c.getMethod("expandNotificationsPanel").invoke(sbs);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ actions

    private void launch(App a, View v) {
        Intent i = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(a.cn)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            Bundle opts = ActivityOptions.makeScaleUpAnimation(v, 0, 0, v.getWidth(), v.getHeight()).toBundle();
            startActivity(i, opts);
        } catch (Exception e) {
            Toast.makeText(this, "Impossible d'ouvrir " + a.label, Toast.LENGTH_SHORT).show();
            return;
        }
        if (drawerOpen) {
            ui.postDelayed(this::closeDrawer, 350);
        }
    }

    private boolean isSystemApp(String pkg) {
        try {
            return (pm.getApplicationInfo(pkg, 0).flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (Exception e) {
            return true;
        }
    }

    private void showMenu(View anchor, App a) {
        final String k = a.key();
        PopupMenu menu = new PopupMenu(this, anchor);
        Menu m = menu.getMenu();
        if (homeKeys.contains(k)) {
            m.add(0, 2, 0, "Retirer de l'écran d'accueil");
        } else {
            m.add(0, 1, 0, "Ajouter à l'écran d'accueil");
        }
        if (dockKeys.contains(k)) {
            m.add(0, 4, 1, "Retirer du dock");
        } else {
            m.add(0, 3, 1, "Ajouter au dock");
        }
        m.add(0, 5, 2, "Infos sur l'appli");
        if (!isSystemApp(a.cn.getPackageName())) {
            m.add(0, 6, 3, "Désinstaller");
        }
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1:
                    if (homeKeys.size() >= MAX_HOME) {
                        Toast.makeText(this, "L'écran d'accueil est plein", Toast.LENGTH_SHORT).show();
                    } else {
                        homeKeys.add(k);
                    }
                    break;
                case 2:
                    homeKeys.remove(k);
                    break;
                case 3:
                    if (dockKeys.size() >= MAX_DOCK) {
                        Toast.makeText(this, "Le dock est plein", Toast.LENGTH_SHORT).show();
                    } else {
                        dockKeys.add(k);
                    }
                    break;
                case 4:
                    dockKeys.remove(k);
                    break;
                case 5:
                    try {
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + a.cn.getPackageName()))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Exception ignored) {
                    }
                    return true;
                case 6:
                    try {
                        startActivity(new Intent(Intent.ACTION_DELETE,
                                Uri.parse("package:" + a.cn.getPackageName()))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Exception ignored) {
                    }
                    return true;
                default:
                    return false;
            }
            saveLists();
            refreshHome();
            return true;
        });
        menu.show();
    }

    // ------------------------------------------------------------------ fil d'actualités (type Discover)

    static class Article {
        String title, link, image, source;
        long time;
    }

    private static final String[][] FEEDS = {
            {"franceinfo", "https://www.francetvinfo.fr/titres.rss"},
            {"Le Monde", "https://www.lemonde.fr/rss/une.xml"},
            {"Numerama", "https://www.numerama.com/feed/"},
            {"Frandroid", "https://www.frandroid.com/feed"}
    };

    private FrameLayout feedLayer;
    private LinearLayout feedHeader;
    private ListView feedList;
    private TextView feedStatus;
    private BaseAdapter feedAdapter;
    private final List<Article> articles = new ArrayList<>();
    private boolean feedOpen = false;
    private boolean feedLoading = false;
    private long feedLoadedAt = 0;
    private final ExecutorService net = Executors.newFixedThreadPool(5);
    private final LruCache<String, Bitmap> imageCache = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override
        protected int sizeOf(String k, Bitmap b) {
            return b.getByteCount();
        }
    };

    private void buildFeed() {
        feedLayer = new FrameLayout(this);
        feedLayer.setBackgroundColor(0xF2121214);
        feedLayer.setClickable(true);
        feedLayer.setVisibility(View.GONE);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        feedLayer.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        feedHeader = new LinearLayout(this);
        feedHeader.setOrientation(LinearLayout.HORIZONTAL);
        feedHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("Actualités");
        title.setTextColor(Color.WHITE);
        title.setTextSize(26);
        title.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        feedHeader.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView refresh = new TextView(this);
        refresh.setText("Actualiser");
        refresh.setTextColor(0xFFA5ABFF);
        refresh.setTextSize(14);
        refresh.setPadding(dp(12), dp(10), dp(12), dp(10));
        refresh.setOnClickListener(v -> loadFeed(true));
        feedHeader.addView(refresh, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(feedHeader, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        feedStatus = new TextView(this);
        feedStatus.setTextColor(0xFFAAAAAA);
        feedStatus.setTextSize(15);
        feedStatus.setGravity(Gravity.CENTER);
        feedStatus.setPadding(dp(24), dp(24), dp(24), dp(24));
        feedStatus.setVisibility(View.GONE);
        col.addView(feedStatus, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        feedList = new ListView(this);
        feedList.setDivider(null);
        feedList.setDividerHeight(dp(12));
        feedList.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        feedList.setOverScrollMode(View.OVER_SCROLL_NEVER);
        feedList.setClipToPadding(false);
        feedAdapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return articles.size();
            }

            @Override
            public Object getItem(int position) {
                return articles.get(position);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                return makeCard(articles.get(position));
            }
        };
        feedList.setAdapter(feedAdapter);
        col.addView(feedList, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(feedLayer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private View makeCard(Article a) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF2A2A30);
        bg.setCornerRadius(dp(20));
        card.setBackground(bg);
        card.setClipToOutline(true);

        if (a.image != null) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackgroundColor(0xFF3A3A40);
            card.addView(iv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(180)));
            loadImage(a.image, iv);
        }

        TextView t = new TextView(this);
        t.setText(a.title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(16);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setMaxLines(4);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(dp(16), dp(14), dp(16), dp(4));
        card.addView(t, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView meta = new TextView(this);
        String when = ago(a.time);
        meta.setText(a.source + (when.isEmpty() ? "" : " · " + when));
        meta.setTextColor(0xFF9E9EA6);
        meta.setTextSize(12);
        meta.setPadding(dp(16), 0, dp(16), dp(14));
        card.addView(meta, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        card.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(a.link))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) {
            }
        });
        return card;
    }

    private String ago(long t) {
        if (t <= 0) return "";
        long m = (System.currentTimeMillis() - t) / 60000;
        if (m < 1) return "à l'instant";
        if (m < 60) return "il y a " + m + " min";
        long h = m / 60;
        if (h < 24) return "il y a " + h + " h";
        return "il y a " + (h / 24) + " j";
    }

    private void setFeedStatus(String s) {
        if (s == null) {
            feedStatus.setVisibility(View.GONE);
        } else {
            feedStatus.setText(s);
            feedStatus.setVisibility(View.VISIBLE);
        }
    }

    private void openFeed() {
        if (feedOpen || drawerOpen) return;
        feedOpen = true;
        int w = root.getWidth() > 0 ? root.getWidth() : dp(400);
        feedLayer.setTranslationX(-w);
        feedLayer.setVisibility(View.VISIBLE);
        feedLayer.animate().translationX(0).setDuration(280)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        homeLayer.animate().translationX(w * 0.25f).alpha(0.4f).setDuration(280).start();
        loadFeed(false);
    }

    private void closeFeed() {
        if (!feedOpen) return;
        feedOpen = false;
        int w = root.getWidth() > 0 ? root.getWidth() : dp(400);
        feedLayer.animate().translationX(-w).setDuration(240)
                .setInterpolator(new DecelerateInterpolator()).withEndAction(() -> {
                    if (!feedOpen) feedLayer.setVisibility(View.GONE);
                }).start();
        homeLayer.animate().translationX(0).alpha(1f).setDuration(240).start();
    }

    private void loadFeed(boolean force) {
        if (feedLoading) return;
        if (!force && !articles.isEmpty()
                && System.currentTimeMillis() - feedLoadedAt < 10 * 60 * 1000) return;
        feedLoading = true;
        setFeedStatus(articles.isEmpty() ? "Chargement…" : null);
        new Thread(() -> {
            List<Future<List<Article>>> fs = new ArrayList<>();
            for (String[] f : FEEDS) {
                final String name = f[0];
                final String url = f[1];
                fs.add(net.submit(() -> fetchFeed(url, name)));
            }
            List<Article> all = new ArrayList<>();
            for (Future<List<Article>> fu : fs) {
                try {
                    all.addAll(fu.get());
                } catch (Exception ignored) {
                }
            }
            Collections.sort(all, (x, y) -> Long.compare(y.time, x.time));
            final List<Article> res = all.size() > 60 ? new ArrayList<>(all.subList(0, 60)) : all;
            ui.post(() -> {
                feedLoading = false;
                if (!res.isEmpty()) {
                    articles.clear();
                    articles.addAll(res);
                    feedLoadedAt = System.currentTimeMillis();
                    feedAdapter.notifyDataSetChanged();
                    setFeedStatus(null);
                } else if (articles.isEmpty()) {
                    setFeedStatus("Impossible de charger les actualités.\nVérifie ta connexion.");
                } else {
                    setFeedStatus(null);
                }
            });
        }).start();
    }

    private HttpURLConnection open(String u) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) PixelLauncher/1.0");
        return c;
    }

    private static String https(String u) {
        return u != null && u.startsWith("http://") ? "https://" + u.substring(7) : u;
    }

    private static final Pattern IMG = Pattern.compile("<img[^>]+src=[\"']([^\"']+)[\"']");

    private List<Article> fetchFeed(String url, String source) {
        List<Article> out = new ArrayList<>();
        HttpURLConnection c = null;
        try {
            c = open(url);
            XmlPullParser p = Xml.newPullParser();
            p.setInput(c.getInputStream(), null);
            Article cur = null;
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    String n = p.getName();
                    if (n.equals("item")) {
                        cur = new Article();
                        cur.source = source;
                    } else if (cur != null) {
                        switch (n) {
                            case "title":
                                cur.title = p.nextText().trim();
                                break;
                            case "link":
                                cur.link = https(p.nextText().trim());
                                break;
                            case "pubDate":
                                cur.time = parseDate(p.nextText().trim());
                                break;
                            case "enclosure":
                            case "media:content":
                            case "media:thumbnail": {
                                String type = p.getAttributeValue(null, "type");
                                String u = p.getAttributeValue(null, "url");
                                boolean okType = type == null || type.startsWith("image");
                                if (cur.image == null && u != null && okType) cur.image = https(u);
                                break;
                            }
                            case "description": {
                                String d = p.nextText();
                                if (cur.image == null) {
                                    Matcher m = IMG.matcher(d);
                                    if (m.find()) cur.image = https(m.group(1));
                                }
                                break;
                            }
                            default:
                                break;
                        }
                    }
                } else if (ev == XmlPullParser.END_TAG && "item".equals(p.getName()) && cur != null) {
                    if (cur.title != null && !cur.title.isEmpty() && cur.link != null) out.add(cur);
                    cur = null;
                }
                ev = p.next();
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        return out;
    }

    private long parseDate(String s) {
        String[] fmts = {"EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss zzz"};
        for (String f : fmts) {
            try {
                Date d = new SimpleDateFormat(f, Locale.ENGLISH).parse(s);
                if (d != null) return d.getTime();
            } catch (Exception ignored) {
            }
        }
        return 0;
    }

    private void loadImage(String url, ImageView iv) {
        Bitmap cached = imageCache.get(url);
        if (cached != null) {
            iv.setImageBitmap(cached);
            return;
        }
        iv.setTag(url);
        net.execute(() -> {
            Bitmap bmp = downloadBitmap(url);
            if (bmp == null) return;
            imageCache.put(url, bmp);
            ui.post(() -> {
                if (url.equals(iv.getTag())) iv.setImageBitmap(bmp);
            });
        });
    }

    private Bitmap downloadBitmap(String u) {
        HttpURLConnection c = null;
        try {
            c = open(u);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > 4 * 1024 * 1024) return null;
            }
            byte[] data = bos.toByteArray();
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            int s = 1;
            while (o.outWidth / (s * 2) >= 900) s *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            return BitmapFactory.decodeByteArray(data, 0, data.length, o);
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
