package com.tos.pixellauncher;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.app.SearchManager;
import android.app.WallpaperColors;
import android.app.WallpaperManager;
import android.app.admin.DevicePolicyManager;
import android.content.pm.LauncherApps;
import android.content.pm.ShortcutInfo;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.res.Resources;
import android.graphics.drawable.BitmapDrawable;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.AlarmClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.LruCache;
import android.util.Xml;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.Collator;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lanceur inspiré du Pixel Launcher : pages d'accueil, icônes déplaçables,
 * widgets, dock, tiroir d'applications et page d'actualités.
 * Code et visuels originaux, aucun élément Google.
 */
public class MainActivity extends Activity {

    private static final int MAX_DOCK = 4;
    private static final int MAX_PAGES = 8;
    private static final int COLUMNS = 4;
    private static final int HOST_ID = 1024;
    private static final int REQ_BIND = 11;
    private static final int REQ_CONFIG = 12;
    private static final int REQ_ICON = 13;
    private static final int REQ_BACKUP = 14;
    private static final int REQ_RESTORE = 15;
    private int homeCols = 4, homeRows = 5, drawerCols = 4;
    private float iconScale = 1f;
    private boolean showLabels = true, showDock = true, showSearch = true, lockLayout = false;
    private LinearLayout suggestBox, suggestRow;
    private int iconShape = 0;
    private boolean themedIcons = false, showDots = true, hideStatus = false, notifDots = true,
            dtapLock = false, darkText = false;
    private String pendingIconKey = null;

    static class App {
        String label;
        ComponentName cn;
        Drawable icon;

        String key() {
            return cn.flattenToString();
        }
    }

    /** Un élément de l'accueil : une icône d'appli ou un widget. */
    static class Item {
        boolean widget;
        String key;
        int widgetId;
        int page, col, row;
        int sx = 1, sy = 1;
    }

    /** État d'un glisser-déposer en cours. */
    static class Drag {
        App app;
        Item item;
        int src; // 0 = tiroir, 1 = accueil, 2 = dock
        View srcView;
        ImageView ghost;
        float offX, offY, startX, startY;
        boolean moved;
        int sx = 1, sy = 1;
    }

    private PackageManager pm;
    private SharedPreferences prefs;
    private final List<App> apps = new ArrayList<>();
    private final Map<String, App> byKey = new HashMap<>();
    private final List<App> filtered = new ArrayList<>();
    private final List<Item> items = new ArrayList<>();
    private final List<String> dockKeys = new ArrayList<>();
    private int pageCount = 1;

    private FrameLayout root;
    private LinearLayout homeLayer;
    private PagedScroll pager;
    private LinearLayout pagesRow;
    private LinearLayout dots;
    private int lastDotPage = -1;
    private LinearLayout dock;
    private LinearLayout searchPill;
    private FrameLayout searchSlot;
    private FrameLayout glanceSlot;
    private TextClock glanceText;
    private View glanceWidgetView;
    private int glanceWidgetId = -1;
    private boolean pendingIsGlance = false;
    private View searchWidgetView;
    private int searchWidgetId = -1;
    private boolean pendingIsSearch = false;
    private FrameLayout drawer;
    private LinearLayout drawerContent;
    private EditText drawerSearch;
    private GridView drawerGrid;
    private BaseAdapter drawerAdapter;
    private LinearLayout dragBar;
    private TextView barRemove, barInfo, barUninstall;
    private View dropHint;

    private AppWidgetHost host;
    private AppWidgetManager awm;
    private int pendingId = -1;
    private AppWidgetProviderInfo pendingInfo = null;

    private Drag drag;
    private float lastX, lastY;
    private long lastDownTime;
    private int edgeDir = 0;
    private int downPagerX = 0;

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

    private final Runnable edgeRun = new Runnable() {
        @Override
        public void run() {
            if (drag == null || edgeDir == 0) return;
            int cur = pager.getPage();
            int tgt = cur + edgeDir;
            if (tgt < 0) return;
            if (tgt >= pageCount) {
                if (pageCount >= MAX_PAGES) return;
                pageCount++;
                newPageView();
                updateDots(true);
                saveAll();
            }
            pager.goToPage(tgt, true);
            ui.postDelayed(this, 800);
        }
    };

    // ------------------------------------------------------------------ cycle de vie

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pm = getPackageManager();
        prefs = getSharedPreferences("launcher", MODE_PRIVATE);
        awm = AppWidgetManager.getInstance(this);
        host = new AppWidgetHost(this, HOST_ID);
        loadSettings();

        Window w = getWindow();
        updateWallpaperColors();
        applySystemUi();
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            w.setNavigationBarContrastEnforced(false);
        }

        buildUi();
        styleGlance();
        NotifService.onChange = () -> ui.post(this::refreshDotsSafe);
        dock.setVisibility(showDock ? View.VISIBLE : View.GONE);
        searchSlot.setVisibility(showSearch ? View.VISIBLE : View.GONE);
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
    protected void onStart() {
        super.onStart();
        try {
            host.startListening();
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        try {
            host.stopListening();
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try {
            unregisterReceiver(pkgReceiver);
        } catch (Exception ignored) {
        }
        NotifService.onChange = null;
        io.shutdown();
        net.shutdown();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (Intent.ACTION_MAIN.equals(intent.getAction())) {
            if (drawerOpen) closeDrawer();
            if (feedOpen) closeFeed();
            if (drag == null) pager.goToPage(0, true);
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

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_BIND) {
            if (resultCode == RESULT_OK && pendingInfo != null) {
                afterBind(pendingId, pendingInfo);
            } else {
                cancelPendingWidget();
            }
        } else if (requestCode == REQ_BACKUP) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) writeBackup(data.getData());
        } else if (requestCode == REQ_RESTORE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) readBackup(data.getData());
        } else if (requestCode == REQ_ICON) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null && pendingIconKey != null) {
                saveCustomIcon(data.getData(), pendingIconKey);
            }
            pendingIconKey = null;
        } else if (requestCode == REQ_CONFIG) {
            if (resultCode == RESULT_OK && pendingInfo != null) {
                placeWidget(pendingId, pendingInfo);
            } else {
                cancelPendingWidget();
            }
        }
    }

    // ------------------------------------------------------------------ interface

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private int screenW() {
        return getResources().getDisplayMetrics().widthPixels;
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
        glanceText = glance;
        glanceSlot = new FrameLayout(this);
        glanceSlot.addView(glance, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        homeLayer.addView(glanceSlot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // pages d'accueil
        pager = new PagedScroll(this);
        pagesRow = new LinearLayout(this);
        pagesRow.setOrientation(LinearLayout.HORIZONTAL);
        pager.addView(pagesRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pager.setOnScrollChangeListener((v, x, y, ox, oy) -> updateDots(false));
        homeLayer.addView(pager, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // indicateur de pages
        dots = new LinearLayout(this);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setGravity(Gravity.CENTER);
        homeLayer.addView(dots, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(18)));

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

        searchPill.setOnLongClickListener(v -> {
            new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                    .setItems(new String[]{"Utiliser le widget de recherche Google"},
                            (dlg, which) -> startGoogleSearchWidget())
                    .show();
            return true;
        });
        searchSlot = new FrameLayout(this);
        searchSlot.addView(searchPill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52), Gravity.CENTER_VERTICAL));
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(60));
        pillLp.setMargins(dp(16), dp(8), dp(16), dp(16));
        homeLayer.addView(searchSlot, pillLp);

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
                } else if (v.getText().toString().trim().length() > 0) {
                    webSearch(v.getText().toString().trim());
                }
                return true;
            }
            return false;
        });
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        sLp.setMargins(dp(16), dp(16), dp(16), dp(8));
        drawerContent.addView(drawerSearch, sLp);

        suggestBox = new LinearLayout(this);
        suggestBox.setOrientation(LinearLayout.VERTICAL);
        suggestBox.setPadding(dp(8), dp(4), dp(8), dp(8));
        suggestBox.setVisibility(View.GONE);
        TextView sTitle = new TextView(this);
        sTitle.setText("Suggestions");
        sTitle.setTextColor(0xFFB8B8C0);
        sTitle.setTextSize(12);
        sTitle.setPadding(dp(10), dp(4), 0, dp(2));
        suggestBox.addView(sTitle);
        suggestRow = new LinearLayout(this);
        suggestRow.setOrientation(LinearLayout.HORIZONTAL);
        suggestBox.addView(suggestRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        drawerContent.addView(suggestBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        drawerGrid = new GridView(this);
        drawerGrid.setNumColumns(drawerCols);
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
                final App a = filtered.get(position);
                View c = makeCell(a, true, true);
                c.setOnLongClickListener(v -> {
                    Drag d = new Drag();
                    d.app = a;
                    d.src = 0;
                    beginDrag(d, v);
                    return true;
                });
                return c;
            }
        };
        drawerGrid.setAdapter(drawerAdapter);
        drawerContent.addView(drawerGrid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(drawer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        buildFeed();

        // ---- barre de dépose (Retirer / Infos / Désinstaller)
        dragBar = new LinearLayout(this);
        dragBar.setOrientation(LinearLayout.HORIZONTAL);
        dragBar.setBackgroundColor(0xCC101012);
        dragBar.setVisibility(View.GONE);
        barRemove = barButton("Retirer");
        barInfo = barButton("Infos");
        barUninstall = barButton("Désinstaller");
        dragBar.addView(barRemove, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        dragBar.addView(barInfo, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        dragBar.addView(barUninstall, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(dragBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- repère de case pendant le glisser
        dropHint = new View(this);
        GradientDrawable hintBg = new GradientDrawable();
        hintBg.setColor(0x33FFFFFF);
        hintBg.setStroke(dp(2), 0x88FFFFFF);
        hintBg.setCornerRadius(dp(16));
        dropHint.setBackground(hintBg);
        dropHint.setVisibility(View.GONE);
        root.addView(dropHint, new FrameLayout.LayoutParams(dp(60), dp(60)));

        applyInsets();
    }

    private TextView barButton(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(14);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), dp(16), dp(8), dp(16));
        return t;
    }

    private void applyInsets() {
        homeLayer.setPadding(0, insetTop, 0, 0);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) searchSlot.getLayoutParams();
        lp.bottomMargin = dp(16) + insetBottom;
        searchSlot.setLayoutParams(lp);
        drawerContent.setPadding(0, insetTop > 0 ? insetTop / 2 : 0, 0, insetBottom);
        dragBar.setPadding(0, insetTop, 0, 0);
        if (feedHeader != null) {
            feedHeader.setPadding(dp(20), insetTop + dp(16), dp(12), dp(8));
            feedList.setPadding(dp(12), dp(8), dp(12), dp(16) + insetBottom);
        }
    }

    // ------------------------------------------------------------------ cellules d'icônes

    private View makeCell(App a, boolean withLabel, boolean inDrawer) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(inDrawer ? Gravity.CENTER_HORIZONTAL : Gravity.CENTER);
        cell.setPadding(dp(2), dp(6), dp(2), dp(6));

        ImageView iv = new ImageView(this);
        Drawable.ConstantState cs = a.icon.getConstantState();
        iv.setImageDrawable(cs != null ? cs.newDrawable(getResources()) : a.icon);
        int sz = Math.round(dp(54) * iconScale);
        FrameLayout box = new FrameLayout(this);
        box.addView(iv, new FrameLayout.LayoutParams(sz, sz));
        if (notifDots && NotifService.active.contains(a.cn.getPackageName())) {
            View dot = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(0xFFFFFFFF);
            g.setStroke(dp(1), 0x55000000);
            dot.setBackground(g);
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(11), dp(11), Gravity.TOP | Gravity.END);
            dlp.setMargins(0, dp(1), dp(1), 0);
            box.addView(dot, dlp);
        }
        cell.addView(box, new LinearLayout.LayoutParams(sz, sz));

        if (withLabel) {
            TextView tv = new TextView(this);
            tv.setText(a.label);
            tv.setTextColor(inDrawer ? Color.WHITE : homeText());
            tv.setTextSize(11.5f);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(dp(2), dp(4), dp(2), 0);
            if (!inDrawer && !darkText) {
                tv.setShadowLayer(dp(3), 0, dp(1), 0x99000000);
            }
            cell.addView(tv, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        cell.setOnClickListener(v -> launch(a, v));
        return cell;
    }

    private CellLayout newPageView() {
        CellLayout cl = new CellLayout(this);
        cl.setPadding(dp(12), dp(4), dp(12), dp(4));
        cl.setGrid(homeCols, homeRows);
        cl.setOnLongClickListener(v -> {
            showHomeMenu();
            return true;
        });
        pagesRow.addView(cl, new LinearLayout.LayoutParams(screenW(), ViewGroup.LayoutParams.MATCH_PARENT));
        return cl;
    }

    private CellLayout pageView(int p) {
        return (CellLayout) pagesRow.getChildAt(Math.max(0, Math.min(p, pagesRow.getChildCount() - 1)));
    }

    private void refreshHome() {
        final int keep = pager.getPage();
        pagesRow.removeAllViews();
        for (int p = 0; p < pageCount; p++) newPageView();

        for (Item it : new ArrayList<>(items)) {
            View v;
            if (it.widget) {
                v = makeWidgetView(it);
                if (v == null) {
                    try {
                        host.deleteAppWidgetId(it.widgetId);
                    } catch (Exception ignored) {
                    }
                    items.remove(it);
                    continue;
                }
            } else {
                final App a = byKey.get(it.key);
                if (a == null) continue; // appli absente : on garde la donnée sans l'afficher
                v = makeCell(a, showLabels, false);
                final Item fit = it;
                v.setOnLongClickListener(view -> {
                    Drag d = new Drag();
                    d.app = a;
                    d.item = fit;
                    d.src = 1;
                    beginDrag(d, view);
                    return true;
                });
            }
            pageView(it.page).addView(v, new CellLayout.LP(it.col, it.row, it.sx, it.sy));
        }

        dock.removeAllViews();
        for (String k : dockKeys) {
            final App a = byKey.get(k);
            if (a == null) continue;
            View c = makeCell(a, false, false);
            c.setOnLongClickListener(view -> {
                Drag d = new Drag();
                d.app = a;
                d.src = 2;
                beginDrag(d, view);
                return true;
            });
            dock.addView(c, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        updateDots(true);
        pager.post(() -> pager.goToPage(keep, false));
    }

    private void updateDots(boolean force) {
        int cur = pager.getPage();
        if (!force && cur == lastDotPage && dots.getChildCount() == pageCount) return;
        lastDotPage = cur;
        dots.removeAllViews();
        dots.setVisibility(pageCount > 1 && showDots ? View.VISIBLE : View.INVISIBLE);
        for (int i = 0; i < pageCount; i++) {
            View d = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(i == cur ? 0xFFFFFFFF : 0x66FFFFFF);
            d.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(6), dp(6));
            lp.setMargins(dp(3), 0, dp(3), 0);
            dots.addView(d, lp);
        }
    }

    // ------------------------------------------------------------------ données

    private void loadApps() {
        io.execute(() -> {
            Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> ris = pm.queryIntentActivities(main, 0);
            final List<App> list = new ArrayList<>();
            String ppkg = prefs.getString("iconpack", null);
            Resources packRes = null;
            Map<String, String> packMap = null;
            if (ppkg != null) {
                try {
                    packRes = pm.getResourcesForApplication(ppkg);
                    packMap = parseAppFilter(packRes, ppkg);
                } catch (Exception ignored) {
                }
            }
            for (ResolveInfo ri : ris) {
                if (ri.activityInfo.packageName.equals(getPackageName())) continue;
                App a = new App();
                a.label = String.valueOf(ri.loadLabel(pm));
                a.cn = new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
                String custom = prefs.getString("name_" + a.key(), null);
                if (custom != null && !custom.isEmpty()) a.label = custom;
                a.icon = pickIcon(ri, a, packRes, packMap, ppkg);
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

        if (!prefs.contains("items") && !prefs.contains("home")) {
            applyDefaults();
        } else {
            loadAll();
        }
        refreshHome();
        filterDrawer(drawerSearch.getText().toString());
        if (glanceWidgetView == null) {
            glanceWidgetId = prefs.getInt("glanceWid", -1);
            showGlanceWidget();
        }
        boolean askedSearch = false;
        if (searchWidgetView == null) {
            searchWidgetId = prefs.getInt("searchWid", -1);
            showSearchWidget();
            if (searchWidgetId == -1 && !prefs.getBoolean("searchAsked", false)) {
                prefs.edit().putBoolean("searchAsked", true).apply();
                if (findGoogleSearchProvider() != null) {
                    startGoogleSearchWidget();
                    askedSearch = true;
                }
            }
        }
        if (!askedSearch) askGlanceOnce();
    }

    private App resolveSlot(String[] pkgs, Intent fallback) {
        for (String p : pkgs) {
            App a = firstAppOfPackage(p);
            if (a != null) return a;
        }
        if (fallback != null) {
            ResolveInfo ri = pm.resolveActivity(fallback, PackageManager.MATCH_DEFAULT_ONLY);
            if (ri != null && ri.activityInfo != null) {
                App a = firstAppOfPackage(ri.activityInfo.packageName);
                if (a != null) return a;
            }
        }
        return null;
    }

    private boolean hasKey(String k) {
        for (Item it : items) if (!it.widget && k.equals(it.key)) return true;
        return dockKeys.contains(k);
    }

    /** Disposition proche d'un Pixel d'origine : dock Téléphone/Messages/Chrome/Appareil photo, rangée Play Store/Gmail/Photos/YouTube. */
    private void applyDefaults() {
        items.clear();
        dockKeys.clear();
        pageCount = 1;

        Intent browser = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER);
        Intent gallery = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY);
        App[] dockApps = {
                resolveSlot(new String[]{"com.google.android.dialer"}, new Intent(Intent.ACTION_DIAL)),
                resolveSlot(new String[]{"com.google.android.apps.messaging"},
                        new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))),
                resolveSlot(new String[]{"com.android.chrome"}, browser),
                resolveSlot(new String[]{"com.google.android.GoogleCamera"},
                        new Intent(MediaStore.ACTION_IMAGE_CAPTURE))
        };
        for (App a : dockApps) {
            if (a != null && !dockKeys.contains(a.key()) && dockKeys.size() < MAX_DOCK) {
                dockKeys.add(a.key());
            }
        }

        App[] homeApps = {
                resolveSlot(new String[]{"com.android.vending"}, null),
                resolveSlot(new String[]{"com.google.android.gm"}, null),
                resolveSlot(new String[]{"com.google.android.apps.photos"}, gallery),
                resolveSlot(new String[]{"com.google.android.youtube"}, null)
        };
        for (App a : homeApps) {
            if (a != null && !hasKey(a.key())) {
                Item it = new Item();
                it.key = a.key();
                placeItem(it);
            }
        }
        saveAll();
    }

    private void resetHome() {
        for (Item it : new ArrayList<>(items)) removeItem(it);
        try {
            if (searchWidgetId != -1) host.deleteAppWidgetId(searchWidgetId);
            if (glanceWidgetId != -1) host.deleteAppWidgetId(glanceWidgetId);
        } catch (Exception ignored) {
        }
        searchWidgetId = -1;
        glanceWidgetId = -1;
        prefs.edit().remove("searchWid").remove("glanceWid")
                .putBoolean("searchAsked", true).putBoolean("glanceAsked", false).apply();
        applyDefaults();
        refreshHome();
        showSearchWidget();
        showGlanceWidget();
        // widgets Pixel par défaut : recherche Google en bas, puis « En un coup d'œil » en haut
        if (findGoogleSearchProvider() != null) startGoogleSearchWidget();
        else askGlanceOnce();
    }

    // ------------------------------------------------------------------ icônes (packs et icône personnalisée)

    private Map<String, String> parseAppFilter(Resources r, String pkg) {
        Map<String, String> out = new HashMap<>();
        try {
            XmlPullParser p;
            int id = r.getIdentifier("appfilter", "xml", pkg);
            if (id != 0) {
                p = r.getXml(id);
            } else {
                p = Xml.newPullParser();
                p.setInput(r.getAssets().open("appfilter.xml"), "UTF-8");
            }
            int ev = p.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && "item".equals(p.getName())) {
                    String comp = p.getAttributeValue(null, "component");
                    String dr = p.getAttributeValue(null, "drawable");
                    if (comp != null && dr != null) {
                        int a = comp.indexOf('{');
                        int b = comp.lastIndexOf('}');
                        if (a >= 0 && b > a) out.put(comp.substring(a + 1, b), dr);
                    }
                }
                ev = p.next();
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private Drawable pickIcon(ResolveInfo ri, App a, Resources pr, Map<String, String> pk, String ppkg) {
        String path = prefs.getString("icon_" + a.key(), null);
        if (path != null) {
            Bitmap b = BitmapFactory.decodeFile(path);
            if (b != null) return new BitmapDrawable(getResources(), b);
        }
        if (pk != null && pr != null) {
            String dn = pk.get(a.cn.flattenToString());
            if (dn == null) dn = pk.get(a.cn.flattenToShortString());
            if (dn != null) {
                int rid = pr.getIdentifier(dn, "drawable", ppkg);
                if (rid != 0) {
                    try {
                        Drawable d = pr.getDrawable(rid, null);
                        if (d != null) return d;
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return styleIcon(ri.loadIcon(pm));
    }

    private void showIconPackPicker() {
        final List<String> pkgs = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        pkgs.add("");
        names.add("Icônes du système");
        String[] actions = {"org.adw.launcher.THEMES", "com.novalauncher.THEME",
                "com.gau.go.launcherex.theme", "com.anddoes.launcher.THEME"};
        for (String act : actions) {
            for (ResolveInfo ri : pm.queryIntentActivities(new Intent(act), 0)) {
                String p = ri.activityInfo.packageName;
                if (pkgs.contains(p)) continue;
                pkgs.add(p);
                names.add(String.valueOf(ri.loadLabel(pm)));
            }
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Pack d'icônes");
        if (pkgs.size() == 1) {
            b.setMessage("Aucun pack d'icônes compatible (format Nova / ADW) n'est installé.\n\n"
                    + "Installe un pack d'icônes de ton choix depuis le Play Store, puis reviens ici pour l'appliquer. "
                    + "Tu peux aussi changer l'icône d'une seule appli : appui long sur l'icône, puis « Changer l'icône ».");
            b.setPositiveButton("OK", null);
        } else {
            b.setItems(names.toArray(new String[0]), (dlg, which) -> {
                if (which == 0) prefs.edit().remove("iconpack").apply();
                else prefs.edit().putString("iconpack", pkgs.get(which)).apply();
                loadApps();
            });
        }
        b.show();
    }

    private void chooseIconImage(String key) {
        pendingIconKey = key;
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            startActivityForResult(i, REQ_ICON);
        } catch (Exception e) {
            Toast.makeText(this, "Aucun sélecteur d'images disponible", Toast.LENGTH_SHORT).show();
        }
    }

    private void saveCustomIcon(final Uri uri, final String key) {
        io.execute(() -> {
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                InputStream in = getContentResolver().openInputStream(uri);
                BitmapFactory.decodeStream(in, null, o);
                in.close();
                int s = 1;
                while (o.outWidth / (s * 2) >= 512) s *= 2;
                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = s;
                in = getContentResolver().openInputStream(uri);
                Bitmap src = BitmapFactory.decodeStream(in, null, o2);
                in.close();
                if (src == null) return;
                int side = Math.min(src.getWidth(), src.getHeight());
                Bitmap sq = Bitmap.createBitmap(src, (src.getWidth() - side) / 2,
                        (src.getHeight() - side) / 2, side, side);
                Bitmap out = Bitmap.createScaledBitmap(sq, 192, 192, true);
                java.io.File dir = new java.io.File(getFilesDir(), "icons");
                dir.mkdirs();
                java.io.File f = new java.io.File(dir, Integer.toHexString(key.hashCode()) + ".png");
                java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                out.compress(Bitmap.CompressFormat.PNG, 100, fo);
                fo.close();
                prefs.edit().putString("icon_" + key, f.getAbsolutePath()).apply();
                ui.post(this::loadApps);
            } catch (Exception e) {
                ui.post(() -> Toast.makeText(this, "Image illisible", Toast.LENGTH_SHORT).show());
            }
        });
    }

    private App firstAppOfPackage(String pkg) {
        for (App a : apps) {
            if (a.cn.getPackageName().equals(pkg)) return a;
        }
        return null;
    }

    private void loadAll() {
        items.clear();
        dockKeys.clear();
        pageCount = Math.max(1, prefs.getInt("pages", 1));
        String s = prefs.getString("items", null);
        try {
            if (s != null) {
                JSONArray arr = new JSONArray(s);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    Item it = new Item();
                    it.widget = o.optBoolean("w", false);
                    if (it.widget) it.widgetId = o.getInt("id");
                    else it.key = o.getString("k");
                    it.page = o.optInt("p", 0);
                    it.col = o.optInt("c", 0);
                    it.row = o.optInt("r", 0);
                    it.sx = o.optInt("sx", 1);
                    it.sy = o.optInt("sy", 1);
                    items.add(it);
                    pageCount = Math.max(pageCount, it.page + 1);
                }
            } else {
                // migration depuis l'ancienne version (liste simple)
                String old = prefs.getString("home", "");
                if (old != null && !old.isEmpty()) {
                    for (String k : old.split(";")) {
                        Item it = new Item();
                        it.key = k;
                        placeItem(it);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        String d = prefs.getString("dock", "");
        if (d != null && !d.isEmpty()) Collections.addAll(dockKeys, d.split(";"));
        pageCount = Math.min(pageCount, MAX_PAGES);
    }

    private void saveAll() {
        JSONArray arr = new JSONArray();
        try {
            for (Item it : items) {
                JSONObject o = new JSONObject();
                o.put("w", it.widget);
                if (it.widget) o.put("id", it.widgetId);
                else o.put("k", it.key);
                o.put("p", it.page);
                o.put("c", it.col);
                o.put("r", it.row);
                o.put("sx", it.sx);
                o.put("sy", it.sy);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        prefs.edit()
                .putString("items", arr.toString())
                .putInt("pages", pageCount)
                .putString("dock", TextUtils.join(";", dockKeys))
                .apply();
    }

    // ------------------------------------------------------------------ grille : placement

    private boolean occupies(Item o) {
        return o.widget || byKey.containsKey(o.key);
    }

    private boolean isFree(int page, int col, int row, int sx, int sy, Item ignore) {
        if (col < 0 || row < 0 || col + sx > homeCols || row + sy > homeRows) return false;
        for (Item o : items) {
            if (o == ignore || o.page != page || !occupies(o)) continue;
            if (col < o.col + o.sx && o.col < col + sx && row < o.row + o.sy && o.row < row + sy) {
                return false;
            }
        }
        return true;
    }

    private int[] findFree(int page, int sx, int sy, Item ignore) {
        for (int r = 0; r + sy <= homeRows; r++) {
            for (int c = 0; c + sx <= homeCols; c++) {
                if (isFree(page, c, r, sx, sy, ignore)) return new int[]{c, r};
            }
        }
        return null;
    }

    private int[] nearestFree(int page, int col, int row, int sx, int sy, Item ignore) {
        int[] best = null;
        int bestD = Integer.MAX_VALUE;
        for (int r = 0; r + sy <= homeRows; r++) {
            for (int c = 0; c + sx <= homeCols; c++) {
                if (!isFree(page, c, r, sx, sy, ignore)) continue;
                int d = Math.abs(c - col) + Math.abs(r - row);
                if (d < bestD) {
                    bestD = d;
                    best = new int[]{c, r};
                }
            }
        }
        return best;
    }

    /** Place l'élément sur la page courante, sinon une autre, sinon crée une page. */
    private boolean placeItem(Item it) {
        int cur = Math.min(pager == null ? 0 : pager.getPage(), pageCount - 1);
        List<Integer> order = new ArrayList<>();
        order.add(cur);
        for (int p = 0; p < pageCount; p++) if (p != cur) order.add(p);
        for (int p : order) {
            int[] s = findFree(p, it.sx, it.sy, null);
            if (s != null) {
                it.page = p;
                it.col = s[0];
                it.row = s[1];
                items.add(it);
                return true;
            }
        }
        if (pageCount >= MAX_PAGES) return false;
        pageCount++;
        it.page = pageCount - 1;
        it.col = 0;
        it.row = 0;
        items.add(it);
        return true;
    }

    private void removeItem(Item it) {
        items.remove(it);
        if (it.widget) {
            try {
                host.deleteAppWidgetId(it.widgetId);
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ glisser-déposer

    private Bitmap snapshot(View v) {
        Bitmap b = Bitmap.createBitmap(Math.max(1, v.getWidth()), Math.max(1, v.getHeight()),
                Bitmap.Config.ARGB_8888);
        try {
            v.draw(new Canvas(b));
        } catch (Exception ignored) {
        }
        return b;
    }

    private void beginDrag(Drag d, View src) {
        if (drag != null) return;
        if (lockLayout && d.src != 0) {
            Toast.makeText(this, "Disposition verrouillée (Paramètres du lanceur)", Toast.LENGTH_SHORT).show();
            return;
        }
        drag = d;
        d.srcView = src;
        d.startX = lastX;
        d.startY = lastY;
        if (d.item != null) {
            d.sx = d.item.sx;
            d.sy = d.item.sy;
        }

        // annule le toucher pour les vues (liste, widget, pager…)
        MotionEvent c = MotionEvent.obtain(lastDownTime, SystemClock.uptimeMillis(),
                MotionEvent.ACTION_CANCEL, lastX, lastY, 0);
        super.dispatchTouchEvent(c);
        c.recycle();

        Bitmap bmp = snapshot(src);
        ImageView g = new ImageView(this);
        g.setImageBitmap(bmp);
        g.setAlpha(0.92f);
        g.setScaleX(1.08f);
        g.setScaleY(1.08f);
        root.addView(g, new FrameLayout.LayoutParams(bmp.getWidth(), bmp.getHeight()));
        d.ghost = g;

        int[] sl = new int[2];
        src.getLocationOnScreen(sl);
        d.offX = Math.max(0, Math.min(lastX - sl[0], bmp.getWidth()));
        d.offY = Math.max(0, Math.min(lastY - sl[1], bmp.getHeight()));
        positionGhost(lastX, lastY);

        if (d.src != 0) src.setVisibility(View.INVISIBLE);
    }

    private void positionGhost(float x, float y) {
        int[] rl = new int[2];
        root.getLocationOnScreen(rl);
        drag.ghost.setTranslationX(x - drag.offX - rl[0]);
        drag.ghost.setTranslationY(y - drag.offY - rl[1]);
    }

    private void updateDrag(float x, float y) {
        Drag d = drag;
        positionGhost(x, y);
        if (!d.moved) {
            if (Math.hypot(x - d.startX, y - d.startY) < dp(12)) return;
            d.moved = true;
            if (d.src == 0) closeDrawer();
            barRemove.setVisibility(d.src == 0 ? View.INVISIBLE : View.VISIBLE);
            boolean isWidget = d.item != null && d.item.widget;
            barInfo.setVisibility(isWidget ? View.INVISIBLE : View.VISIBLE);
            barUninstall.setVisibility(isWidget ? View.INVISIBLE : View.VISIBLE);
            dragBar.setVisibility(View.VISIBLE);
        }

        // défilement automatique sur les bords
        int sw = root.getWidth();
        int zone = dp(36);
        int dir = x < zone ? -1 : (x > sw - zone ? 1 : 0);
        if (dir != 0 && !inHomeRegion(y)) dir = 0;
        if (dir != edgeDir) {
            edgeDir = dir;
            ui.removeCallbacks(edgeRun);
            if (dir != 0) ui.postDelayed(edgeRun, 600);
        }

        // surbrillance
        highlightBar(-1);
        dropHint.setVisibility(View.GONE);
        if (y <= dragBar.getBottom()) {
            highlightBar((int) (x / (sw / 3f)));
        } else if (isAppDrag(d) && inDockRegion(y)) {
            // dépose dans le dock
        } else if (inHomeRegion(y)) {
            int[] s = targetSpot(d, x, y);
            if (s != null) {
                CellLayout cl = pageView(s[0]);
                int[] loc = new int[2];
                cl.getLocationOnScreen(loc);
                int[] rl = new int[2];
                root.getLocationOnScreen(rl);
                float cw = cl.cellW(), ch = cl.cellH();
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) dropHint.getLayoutParams();
                lp.width = Math.round(cw * d.sx);
                lp.height = Math.round(ch * d.sy);
                dropHint.setLayoutParams(lp);
                dropHint.setTranslationX(loc[0] - rl[0] + cl.getPaddingLeft() + s[1] * cw);
                dropHint.setTranslationY(loc[1] - rl[1] + cl.getPaddingTop() + s[2] * ch);
                dropHint.setVisibility(View.VISIBLE);
            }
        }
    }

    private void highlightBar(int idx) {
        barRemove.setBackgroundColor(idx == 0 ? 0x55FFFFFF : 0);
        barInfo.setBackgroundColor(idx == 1 ? 0x55FFFFFF : 0);
        barUninstall.setBackgroundColor(idx == 2 ? 0x55FFFFFF : 0);
    }

    private boolean isAppDrag(Drag d) {
        return !(d.item != null && d.item.widget);
    }

    private boolean inHomeRegion(float y) {
        int[] l = new int[2];
        pager.getLocationOnScreen(l);
        return y >= l[1] && y <= l[1] + pager.getHeight();
    }

    private boolean inDockRegion(float y) {
        if (!showDock) return false;
        int[] l = new int[2];
        dock.getLocationOnScreen(l);
        return y >= l[1] - dp(8) && y <= l[1] + dock.getHeight() + dp(8);
    }

    /** Renvoie {page, col, row} de la case libre la plus proche du doigt, ou null. */
    private int[] targetSpot(Drag d, float x, float y) {
        int page = Math.min(pager.getPage(), pageCount - 1);
        CellLayout cl = pageView(page);
        int[] loc = new int[2];
        cl.getLocationOnScreen(loc);
        float cw = cl.cellW(), ch = cl.cellH();
        if (cw <= 0 || ch <= 0) return null;
        int col, row;
        if (d.item != null && d.item.widget) {
            col = Math.round((x - d.offX - loc[0] - cl.getPaddingLeft()) / cw);
            row = Math.round((y - d.offY - loc[1] - cl.getPaddingTop()) / ch);
        } else {
            col = (int) Math.floor((x - loc[0] - cl.getPaddingLeft()) / cw);
            row = (int) Math.floor((y - loc[1] - cl.getPaddingTop()) / ch);
        }
        col = Math.max(0, Math.min(col, homeCols - d.sx));
        row = Math.max(0, Math.min(row, homeRows - d.sy));
        int[] s = nearestFree(page, col, row, d.sx, d.sy, d.item);
        return s == null ? null : new int[]{page, s[0], s[1]};
    }

    private void endDrag(float x, float y, boolean commit) {
        Drag d = drag;
        drag = null;
        ui.removeCallbacks(edgeRun);
        edgeDir = 0;
        int barBottom = dragBar.getBottom();
        root.removeView(d.ghost);
        dropHint.setVisibility(View.GONE);
        dragBar.setVisibility(View.GONE);
        highlightBar(-1);

        if (!d.moved) {
            d.srcView.setVisibility(View.VISIBLE);
            if (commit) showItemMenu(d);
            return;
        }

        boolean handled = false;
        if (commit) {
            if (y <= barBottom) {
                handled = dropOnBar(d, x);
            } else if (isAppDrag(d) && inDockRegion(y)) {
                handled = dropOnDock(d, x);
            } else if (inHomeRegion(y)) {
                handled = dropOnHome(d, x, y);
            }
        }
        if (handled) {
            saveAll();
            refreshHome();
        } else {
            d.srcView.setVisibility(View.VISIBLE);
        }
    }

    private boolean dropOnBar(Drag d, float x) {
        int idx = (int) (x / (root.getWidth() / 3f));
        if (idx == 0) {
            if (d.src == 1) {
                removeItem(d.item);
                return true;
            }
            if (d.src == 2) {
                dockKeys.remove(d.app.key());
                return true;
            }
            return false;
        }
        if (d.app == null) return false;
        String pkg = d.app.cn.getPackageName();
        try {
            if (idx == 1) {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } else if (!isSystemApp(pkg)) {
                startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } else {
                Toast.makeText(this, "Appli système : désinstallation impossible", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private boolean dropOnDock(Drag d, float x) {
        if (lockLayout) return false;
        String k = d.app.key();
        List<String> nd = new ArrayList<>(dockKeys);
        boolean wasIn = nd.remove(k);
        if (!wasIn && nd.size() >= MAX_DOCK) {
            Toast.makeText(this, "Le dock est plein", Toast.LENGTH_SHORT).show();
            return false;
        }
        float slot = dock.getWidth() / (float) Math.max(1, nd.size() + 1);
        int idx = Math.max(0, Math.min((int) (x / slot), nd.size()));
        nd.add(idx, k);
        dockKeys.clear();
        dockKeys.addAll(nd);
        if (d.src == 1) items.remove(d.item);
        return true;
    }

    private boolean dropOnHome(Drag d, float x, float y) {
        if (lockLayout) {
            Toast.makeText(this, "Disposition verrouillée", Toast.LENGTH_SHORT).show();
            return false;
        }
        int[] s = targetSpot(d, x, y);
        if (s == null) {
            Toast.makeText(this, "Pas de place sur cette page", Toast.LENGTH_SHORT).show();
            return false;
        }
        if (d.src == 1) {
            d.item.page = s[0];
            d.item.col = s[1];
            d.item.row = s[2];
        } else {
            Item it = new Item();
            it.key = d.app.key();
            it.page = s[0];
            it.col = s[1];
            it.row = s[2];
            items.add(it);
            if (d.src == 2) dockKeys.remove(d.app.key());
        }
        return true;
    }

    private void showItemMenu(Drag d) {
        if (d.item != null && d.item.widget) {
            PopupMenu m = new PopupMenu(this, d.srcView);
            m.getMenu().add(0, 2, 0, "Redimensionner");
            m.getMenu().add(0, 1, 1, "Retirer le widget");
            m.setOnMenuItemClickListener(i -> {
                if (i.getItemId() == 2) {
                    resizeWidget(d.item);
                    return true;
                }
                removeItem(d.item);
                saveAll();
                refreshHome();
                return true;
            });
            m.show();
        } else {
            showMenu(d.srcView, d.app, d.item);
        }
    }

    // ------------------------------------------------------------------ menu de l'accueil

    private void showHomeMenu() {
        if (drag != null) return;
        final int cur = pager.getPage();
        boolean empty = true;
        for (Item it : items) if (it.page == cur && occupies(it)) empty = false;
        final boolean canDelete = empty && pageCount > 1;

        List<String> labels = new ArrayList<>();
        labels.add("Widgets");
        labels.add("Ajouter une page");
        if (canDelete) labels.add("Supprimer cette page");
        labels.add("En un coup d'œil (Pixel)");
        labels.add("Barre de recherche Google");
        labels.add("Paramètres du lanceur");
        labels.add("Pack d'icônes");
        labels.add("Réinitialiser l'accueil (style Pixel)");
        labels.add("Fond d'écran");

        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setItems(labels.toArray(new String[0]), (dlg, which) -> {
                    String l = labels.get(which);
                    if (l.equals("Widgets")) {
                        showWidgetPicker();
                    } else if (l.equals("Ajouter une page")) {
                        addPage();
                    } else if (l.equals("Supprimer cette page")) {
                        deletePage(cur);
                    } else if (l.startsWith("En un coup")) {
                        startGlanceWidget();
                    } else if (l.equals("Barre de recherche Google")) {
                        startGoogleSearchWidget();
                    } else if (l.equals("Paramètres du lanceur")) {
                        showSettings();
                    } else if (l.equals("Pack d'icônes")) {
                        showIconPackPicker();
                    } else if (l.startsWith("Réinitialiser")) {
                        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                                .setMessage("Remplacer les icônes et widgets de l'accueil par la disposition Pixel par défaut (recherche Google en bas, « En un coup d'œil » en haut si disponible) ? Android te demandera d'autoriser chaque widget.")
                                .setPositiveButton("Réinitialiser", (d2, w2) -> resetHome())
                                .setNegativeButton("Annuler", null)
                                .show();
                    } else {
                        try {
                            startActivity(Intent.createChooser(new Intent(Intent.ACTION_SET_WALLPAPER),
                                    "Fond d'écran"));
                        } catch (Exception ignored) {
                        }
                    }
                })
                .show();
    }

    private void addPage() {
        if (pageCount >= MAX_PAGES) {
            Toast.makeText(this, "Nombre maximal de pages atteint", Toast.LENGTH_SHORT).show();
            return;
        }
        pageCount++;
        saveAll();
        refreshHome();
        final int last = pageCount - 1;
        pager.postDelayed(() -> pager.goToPage(last, true), 100);
    }

    private void deletePage(int p) {
        if (pageCount <= 1) return;
        for (Item it : items) {
            if (it.page > p) it.page--;
        }
        pageCount--;
        saveAll();
        refreshHome();
    }

    // ------------------------------------------------------------------ widgets

    private void showWidgetPicker() {
        final List<AppWidgetProviderInfo> all = new ArrayList<>();
        for (AppWidgetProviderInfo p : awm.getInstalledProviders()) {
            if ((p.widgetCategory & AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN) != 0) {
                all.add(p);
            }
        }
        final Collator collator = Collator.getInstance();
        Collections.sort(all, new Comparator<AppWidgetProviderInfo>() {
            @Override
            public int compare(AppWidgetProviderInfo a, AppWidgetProviderInfo b) {
                String x = a.provider.getPackageName() + a.loadLabel(pm);
                String y = b.provider.getPackageName() + b.loadLabel(pm);
                return collator.compare(x, y);
            }
        });
        if (all.isEmpty()) {
            Toast.makeText(this, "Aucun widget disponible", Toast.LENGTH_SHORT).show();
            return;
        }

        final List<AppWidgetProviderInfo> shown = new ArrayList<>(all);
        final Map<AppWidgetProviderInfo, String> appNames = new HashMap<>();
        final Map<AppWidgetProviderInfo, String> haystack = new HashMap<>();
        for (AppWidgetProviderInfo p : all) {
            String appName;
            try {
                appName = String.valueOf(pm.getApplicationLabel(
                        pm.getApplicationInfo(p.provider.getPackageName(), 0)));
            } catch (Exception e) {
                appName = p.provider.getPackageName();
            }
            appNames.put(p, appName);
            haystack.put(p, (String.valueOf(p.loadLabel(pm)) + " " + appName).toLowerCase(Locale.getDefault()));
        }

        final BaseAdapter adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return shown.size();
            }

            @Override
            public Object getItem(int i) {
                return shown.get(i);
            }

            @Override
            public long getItemId(int i) {
                return i;
            }

            @Override
            public View getView(int i, View cv, ViewGroup parent) {
                AppWidgetProviderInfo p = shown.get(i);
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(16), dp(8), dp(16), dp(8));

                ImageView iv = new ImageView(MainActivity.this);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                Drawable pv = null;
                try {
                    pv = p.loadPreviewImage(MainActivity.this, 0);
                    if (pv == null) pv = p.loadIcon(MainActivity.this, 0);
                } catch (Exception ignored) {
                }
                if (pv != null) iv.setImageDrawable(pv);
                row.addView(iv, new LinearLayout.LayoutParams(dp(72), dp(56)));

                LinearLayout textCol = new LinearLayout(MainActivity.this);
                textCol.setOrientation(LinearLayout.VERTICAL);
                textCol.setPadding(dp(14), 0, 0, 0);
                TextView t = new TextView(MainActivity.this);
                t.setText(p.loadLabel(pm));
                t.setTextColor(Color.WHITE);
                t.setTextSize(16);
                textCol.addView(t);
                TextView sub = new TextView(MainActivity.this);
                int[] sp = widgetSpan(p);
                sub.setText(appNames.get(p) + " · " + sp[0] + "×" + sp[1]);
                sub.setTextColor(0xFF9E9EA6);
                sub.setTextSize(12);
                textCol.addView(sub);
                row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                return row;
            }
        };

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        EditText search = new EditText(this);
        search.setHint("Rechercher un widget (météo, horloge…)");
        search.setHintTextColor(0xFFAAAAAA);
        search.setTextColor(Color.WHITE);
        search.setTextSize(15);
        search.setSingleLine(true);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(0xFF38383D);
        sbg.setCornerRadius(dp(24));
        search.setBackground(sbg);
        Drawable lens = getDrawable(R.drawable.ic_search).mutate();
        lens.setTint(0xFFCCCCCC);
        search.setCompoundDrawablesRelativeWithIntrinsicBounds(lens, null, null, null);
        search.setCompoundDrawablePadding(dp(10));
        search.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        slp.setMargins(dp(16), dp(8), dp(16), dp(8));
        box.addView(search, slp);

        ListView lv = new ListView(this);
        lv.setAdapter(adapter);
        box.addView(lv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.round(getResources().getDisplayMetrics().heightPixels * 0.55f)));

        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                String q = s.toString().trim().toLowerCase(Locale.getDefault());
                shown.clear();
                for (AppWidgetProviderInfo p : all) {
                    if (q.isEmpty() || haystack.get(p).contains(q)) shown.add(p);
                }
                adapter.notifyDataSetChanged();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        final AlertDialog dlg = new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Widgets")
                .setView(box)
                .setNegativeButton("Annuler", null)
                .create();
        lv.setOnItemClickListener((p, v, pos, id) -> {
            dlg.dismiss();
            pendingIsSearch = false;
            pendingIsGlance = false;
            addWidget(shown.get(pos));
        });
        dlg.getWindow().setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dlg.show();
    }

    /** Taille en cases (colonnes, lignes) d'un widget. */
    private int[] widgetSpan(AppWidgetProviderInfo p) {
        int sx, sy;
        if (Build.VERSION.SDK_INT >= 31 && p.targetCellWidth > 0 && p.targetCellHeight > 0) {
            sx = p.targetCellWidth;
            sy = p.targetCellHeight;
        } else {
            float den = getResources().getDisplayMetrics().density;
            sx = (int) Math.ceil((p.minWidth / den + 30) / 70.0);
            sy = (int) Math.ceil((p.minHeight / den + 30) / 70.0);
        }
        sx = Math.max(1, Math.min(sx, homeCols));
        sy = Math.max(1, Math.min(sy, homeRows));
        return new int[]{sx, sy};
    }

    private void addWidget(AppWidgetProviderInfo info) {
        int id = host.allocateAppWidgetId();
        pendingId = id;
        pendingInfo = info;
        boolean bound = false;
        try {
            bound = awm.bindAppWidgetIdIfAllowed(id, info.provider);
        } catch (Exception ignored) {
        }
        if (bound) {
            afterBind(id, info);
            return;
        }
        Intent i = new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND);
        i.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        i.putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider);
        try {
            startActivityForResult(i, REQ_BIND);
        } catch (Exception e) {
            cancelPendingWidget();
            Toast.makeText(this, "Impossible d'ajouter ce widget", Toast.LENGTH_SHORT).show();
        }
    }

    private void afterBind(int id, AppWidgetProviderInfo info) {
        if (info.configure != null) {
            try {
                host.startAppWidgetConfigureActivityForResult(this, id, 0, REQ_CONFIG, null);
                return;
            } catch (Exception ignored) {
            }
        }
        placeWidget(id, info);
    }

    private void cancelPendingWidget() {
        boolean wasSearch = pendingIsSearch;
        pendingIsSearch = false;
        pendingIsGlance = false;
        if (pendingId != -1) {
            try {
                host.deleteAppWidgetId(pendingId);
            } catch (Exception ignored) {
            }
        }
        pendingId = -1;
        pendingInfo = null;
        if (wasSearch) ui.post(this::askGlanceOnce);
    }

    private void placeWidget(int id, AppWidgetProviderInfo info) {
        if (pendingIsSearch) {
            pendingIsSearch = false;
            pendingId = -1;
            pendingInfo = null;
            searchWidgetId = id;
            prefs.edit().putInt("searchWid", id).apply();
            showSearchWidget();
            askGlanceOnce();
            return;
        }
        if (pendingIsGlance) {
            pendingIsGlance = false;
            pendingId = -1;
            pendingInfo = null;
            glanceWidgetId = id;
            prefs.edit().putInt("glanceWid", id).apply();
            showGlanceWidget();
            return;
        }
        int[] sp = widgetSpan(info);
        Item it = new Item();
        it.widget = true;
        it.widgetId = id;
        it.sx = sp[0];
        it.sy = sp[1];
        pendingId = -1;
        pendingInfo = null;
        if (!placeItem(it)) {
            try {
                host.deleteAppWidgetId(id);
            } catch (Exception ignored) {
            }
            Toast.makeText(this, "Pas de place pour ce widget", Toast.LENGTH_SHORT).show();
            return;
        }
        saveAll();
        refreshHome();
        final int p = it.page;
        pager.postDelayed(() -> pager.goToPage(p, true), 100);
    }

    private View makeWidgetView(final Item it) {
        AppWidgetProviderInfo info = awm.getAppWidgetInfo(it.widgetId);
        if (info == null) return null;
        final AppWidgetHostView hv = host.createView(this, it.widgetId, info);
        hv.setAppWidget(it.widgetId, info);
        final WidgetFrame f = new WidgetFrame(this);
        f.setPadding(dp(4), dp(4), dp(4), dp(4));
        f.addView(hv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        f.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                o.setRoundRect(dp(4), dp(4), v.getWidth() - dp(4), v.getHeight() - dp(4), dp(20));
            }
        });
        f.setClipToOutline(true);
        f.setOnLongPress(() -> {
            Drag d = new Drag();
            d.item = it;
            d.src = 1;
            beginDrag(d, f);
        });
        f.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) {
                float den = getResources().getDisplayMetrics().density;
                int w = Math.round((r - l - dp(8)) / den);
                int h = Math.round((b - t - dp(8)) / den);
                try {
                    hv.updateAppWidgetSize(null, w, h, w, h);
                } catch (Exception ignored) {
                }
            }
        });
        return f;
    }


    // ------------------------------------------------------------------ widget de recherche Google (barre du bas)

    private AppWidgetProviderInfo findGoogleSearchProvider() {
        AppWidgetProviderInfo best = null;
        int bestScore = 0;
        for (AppWidgetProviderInfo p : awm.getInstalledProviders()) {
            if (!"com.google.android.googlequicksearchbox".equals(p.provider.getPackageName())) continue;
            String cls = p.provider.getClassName().toLowerCase(Locale.ROOT);
            String lbl = String.valueOf(p.loadLabel(pm)).toLowerCase(Locale.ROOT).trim();
            int score = 0;
            if (cls.contains("searchwidgetprovider")) score = 3;
            else if (lbl.equals("recherche") || lbl.equals("search") || lbl.equals("recherche google")
                    || lbl.equals("google search")) score = 2;
            else if (cls.contains("search") && !cls.contains("weather")) score = 1;
            if (score > bestScore) {
                bestScore = score;
                best = p;
            }
        }
        return best;
    }

    private void startGoogleSearchWidget() {
        if (searchWidgetId != -1) {
            Toast.makeText(this, "Le widget de recherche est déjà en place (appui long dessus pour le retirer)",
                    Toast.LENGTH_LONG).show();
            return;
        }
        AppWidgetProviderInfo info = findGoogleSearchProvider();
        if (info == null) {
            Toast.makeText(this, "Widget de recherche Google introuvable : l'appli Google est-elle installée ?",
                    Toast.LENGTH_LONG).show();
            return;
        }
        pendingIsSearch = true;
        addWidget(info);
    }

    private void showSearchWidget() {
        if (searchWidgetView != null) {
            searchSlot.removeView(searchWidgetView);
            searchWidgetView = null;
        }
        searchPill.setVisibility(View.VISIBLE);
        if (searchWidgetId == -1) return;
        AppWidgetProviderInfo info = awm.getAppWidgetInfo(searchWidgetId);
        if (info == null) {
            searchWidgetId = -1;
            prefs.edit().remove("searchWid").apply();
            return;
        }
        final AppWidgetHostView hv = host.createView(this, searchWidgetId, info);
        hv.setAppWidget(searchWidgetId, info);
        final WidgetFrame f = new WidgetFrame(this);
        f.addView(hv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        f.setOnLongPress(() -> new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setItems(new String[]{"Retirer le widget de recherche"}, (dlg, which) -> {
                    try {
                        host.deleteAppWidgetId(searchWidgetId);
                    } catch (Exception ignored) {
                    }
                    searchWidgetId = -1;
                    prefs.edit().remove("searchWid").apply();
                    showSearchWidget();
                }).show());
        f.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) {
                float den = getResources().getDisplayMetrics().density;
                int w = Math.round((r - l) / den);
                int h = Math.round((b - t) / den);
                try {
                    hv.updateAppWidgetSize(null, w, h, w, h);
                } catch (Exception ignored) {
                }
            }
        });
        searchSlot.addView(f, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        searchWidgetView = f;
        searchPill.setVisibility(View.GONE);
    }


    // ------------------------------------------------------------------ widget « En un coup d'œil » (haut de l'accueil)

    private AppWidgetProviderInfo findGlanceProvider() {
        AppWidgetProviderInfo best = null;
        int bestScore = 0;
        for (AppWidgetProviderInfo p : awm.getInstalledProviders()) {
            String cls = p.provider.getClassName().toLowerCase(Locale.ROOT);
            String lbl = String.valueOf(p.loadLabel(pm)).toLowerCase(Locale.ROOT);
            int score = 0;
            if (lbl.contains("coup d") || lbl.contains("at a glance")) score = 3;
            else if (cls.contains("ataglance") || cls.contains("smartspace")) score = 2;
            if (score > bestScore) {
                bestScore = score;
                best = p;
            }
        }
        return best;
    }

    private void askGlanceOnce() {
        if (glanceWidgetId != -1 || prefs.getBoolean("glanceAsked", false)) return;
        prefs.edit().putBoolean("glanceAsked", true).apply();
        if (findGlanceProvider() != null) startGlanceWidget();
    }

    private void startGlanceWidget() {
        if (glanceWidgetId != -1) {
            Toast.makeText(this, "Le widget est déjà en place (appui long dessus pour le retirer)",
                    Toast.LENGTH_LONG).show();
            return;
        }
        AppWidgetProviderInfo info = findGlanceProvider();
        if (info == null) {
            Toast.makeText(this, "Widget « En un coup d'œil » introuvable sur ce téléphone (réservé aux Pixel). La date reste affichée.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        pendingIsGlance = true;
        addWidget(info);
    }

    private void showGlanceWidget() {
        if (glanceWidgetView != null) {
            glanceSlot.removeView(glanceWidgetView);
            glanceWidgetView = null;
        }
        glanceText.setVisibility(View.VISIBLE);
        if (glanceWidgetId == -1) return;
        AppWidgetProviderInfo info = awm.getAppWidgetInfo(glanceWidgetId);
        if (info == null) {
            glanceWidgetId = -1;
            prefs.edit().remove("glanceWid").apply();
            return;
        }
        final AppWidgetHostView hv = host.createView(this, glanceWidgetId, info);
        hv.setAppWidget(glanceWidgetId, info);
        final WidgetFrame f = new WidgetFrame(this);
        f.addView(hv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        f.setOnLongPress(() -> new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setItems(new String[]{"Retirer le widget"}, (dlg, which) -> {
                    try {
                        host.deleteAppWidgetId(glanceWidgetId);
                    } catch (Exception ignored) {
                    }
                    glanceWidgetId = -1;
                    prefs.edit().remove("glanceWid").apply();
                    showGlanceWidget();
                }).show());
        f.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) {
                float den = getResources().getDisplayMetrics().density;
                int w = Math.round((r - l) / den);
                int h = Math.round((b - t) / den);
                try {
                    hv.updateAppWidgetSize(null, w, h, w, h);
                } catch (Exception ignored) {
                }
            }
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(88));
        lp.setMargins(dp(12), dp(12), dp(12), 0);
        glanceSlot.addView(f, lp);
        glanceWidgetView = f;
        glanceText.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------------ paramètres du lanceur

    private void loadSettings() {
        homeCols = prefs.getInt("cols", 4);
        homeRows = prefs.getInt("rows", 5);
        drawerCols = prefs.getInt("dcols", 4);
        iconScale = prefs.getInt("iscale", 100) / 100f;
        showLabels = prefs.getBoolean("labels", true);
        showDock = prefs.getBoolean("dockOn", true);
        showSearch = prefs.getBoolean("searchOn", true);
        lockLayout = prefs.getBoolean("lock", false);
        iconShape = Math.max(0, Math.min(5, prefs.getInt("shape", 0)));
        themedIcons = prefs.getBoolean("themed", false);
        showDots = prefs.getBoolean("dotsOn", true);
        hideStatus = prefs.getBoolean("hideStatus", false);
        notifDots = prefs.getBoolean("notifDots", true);
        dtapLock = prefs.getBoolean("dtap", false);
    }

    private int[] range(int n) {
        int[] r = new int[n];
        for (int i = 0; i < n; i++) r[i] = i + 1;
        return r;
    }

    private void chooseNumber(String title, final int[] values, int current,
                              final java.util.function.IntConsumer cb) {
        String[] labels = new String[values.length];
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            labels[i] = String.valueOf(values[i]);
            if (values[i] == current) checked = i;
        }
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle(title)
                .setSingleChoiceItems(labels, checked, (dlg, which) -> {
                    dlg.dismiss();
                    cb.accept(values[which]);
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    // ------------------------------------------------------------------ formes d'icônes, icônes thématiques

    private Path shapePath(int S) {
        Path p = new Path();
        switch (iconShape) {
            case 1:
                p.addCircle(S / 2f, S / 2f, S / 2f, Path.Direction.CW);
                break;
            case 2:
                p.addRoundRect(new RectF(0, 0, S, S), S * 0.32f, S * 0.32f, Path.Direction.CW);
                break;
            case 3:
                p.addRoundRect(new RectF(0, 0, S, S), S * 0.16f, S * 0.16f, Path.Direction.CW);
                break;
            case 4: {
                float big = S / 2f, small = S * 0.08f;
                p.addRoundRect(new RectF(0, 0, S, S),
                        new float[]{big, big, big, big, big, big, small, small}, Path.Direction.CW);
                break;
            }
            case 5:
                p.addRect(0, 0, S, S, Path.Direction.CW);
                break;
            default:
                p.addRoundRect(new RectF(0, 0, S, S), S * 0.30f, S * 0.30f, Path.Direction.CW);
                break;
        }
        return p;
    }

    /** Applique la forme choisie et, si possible, le thème Material You aux icônes du système. */
    private Drawable styleIcon(Drawable d) {
        if (iconShape == 0 && !themedIcons) return d;
        try {
            final int S = 192;
            Bitmap out = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            c.clipPath(shapePath(S));
            if (d instanceof AdaptiveIconDrawable) {
                AdaptiveIconDrawable ad = (AdaptiveIconDrawable) d;
                int full = Math.round(S * 108f / 72f);
                int off = (full - S) / 2;
                Drawable mono = Build.VERSION.SDK_INT >= 33 ? ad.getMonochrome() : null;
                if (themedIcons && mono != null && Build.VERSION.SDK_INT >= 31) {
                    c.drawColor(getColor(android.R.color.system_accent1_100));
                    mono = mono.mutate();
                    mono.setTint(getColor(android.R.color.system_accent1_700));
                    mono.setBounds(-off, -off, full - off, full - off);
                    mono.draw(c);
                } else {
                    Drawable bg = ad.getBackground();
                    Drawable fg = ad.getForeground();
                    if (bg != null) {
                        bg.setBounds(-off, -off, full - off, full - off);
                        bg.draw(c);
                    }
                    if (fg != null) {
                        fg.setBounds(-off, -off, full - off, full - off);
                        fg.draw(c);
                    }
                }
            } else {
                if (themedIcons && Build.VERSION.SDK_INT >= 31) {
                    c.drawColor(getColor(android.R.color.system_accent1_100));
                } else {
                    c.drawColor(Color.WHITE);
                }
                int pad = S / 6;
                d.setBounds(pad, pad, S - pad, S - pad);
                d.draw(c);
            }
            return new BitmapDrawable(getResources(), out);
        } catch (Exception e) {
            return d;
        }
    }

    // ------------------------------------------------------------------ couleurs, barre d'état, gestes

    private int homeText() {
        return darkText ? 0xFF1F1F23 : Color.WHITE;
    }

    private void updateWallpaperColors() {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                WallpaperColors wc = WallpaperManager.getInstance(this)
                        .getWallpaperColors(WallpaperManager.FLAG_SYSTEM);
                darkText = wc != null && (wc.getColorHints() & WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0;
            } catch (Exception ignored) {
            }
        }
    }

    private void applySystemUi() {
        int f = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (hideStatus) f |= View.SYSTEM_UI_FLAG_FULLSCREEN;
        if (darkText) {
            f |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        getWindow().getDecorView().setSystemUiVisibility(f);
        if (root != null) root.requestApplyInsets();
    }

    private void styleGlance() {
        glanceText.setTextColor(homeText());
        if (darkText) glanceText.setShadowLayer(0, 0, 0, 0);
        else glanceText.setShadowLayer(dp(3), 0, dp(1), 0x66000000);
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean old = darkText;
        updateWallpaperColors();
        if (old != darkText) {
            styleGlance();
            applySystemUi();
            refreshHome();
        }
    }

    private boolean isEmptyHomeSpot(float x, float y) {
        if (!inHomeRegion(y)) return false;
        CellLayout cl = pageView(pager.getPage());
        int[] loc = new int[2];
        for (int i = 0; i < cl.getChildCount(); i++) {
            View v = cl.getChildAt(i);
            v.getLocationOnScreen(loc);
            if (x >= loc[0] && x <= loc[0] + v.getWidth() && y >= loc[1] && y <= loc[1] + v.getHeight()) {
                return false;
            }
        }
        return true;
    }

    private void lockScreen() {
        DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(DEVICE_POLICY_SERVICE);
        ComponentName admin = new ComponentName(this, LockAdmin.class);
        try {
            if (dpm.isAdminActive(admin)) {
                dpm.lockNow();
            } else {
                Intent i = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
                i.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin);
                i.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                        "Permet uniquement de verrouiller l'écran par double appui sur l'accueil.");
                startActivity(i);
            }
        } catch (Exception ignored) {
        }
    }

    private boolean notifAccessGranted() {
        String s = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(getPackageName());
    }

    private void refreshDotsSafe() {
        if (drag != null) return;
        refreshHome();
        drawerAdapter.notifyDataSetChanged();
    }

    private void webSearch(String q) {
        try {
            Intent i = new Intent(Intent.ACTION_WEB_SEARCH);
            i.putExtra(SearchManager.QUERY, q);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/search?q=" + Uri.encode(q)))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) {
            }
        }
    }

    private List<ShortcutInfo> appShortcuts(String pkg) {
        List<ShortcutInfo> out = new ArrayList<>();
        try {
            LauncherApps la = (LauncherApps) getSystemService(LAUNCHER_APPS_SERVICE);
            LauncherApps.ShortcutQuery q = new LauncherApps.ShortcutQuery();
            q.setPackage(pkg);
            q.setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC
                    | LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                    | LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED);
            List<ShortcutInfo> l = la.getShortcuts(q, android.os.Process.myUserHandle());
            if (l != null) {
                for (int i = 0; i < l.size() && out.size() < 4; i++) out.add(l.get(i));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private void chooseOption(String title, final String[] labels, int current,
                              final java.util.function.IntConsumer cb) {
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle(title)
                .setSingleChoiceItems(labels, current, (dlg, which) -> {
                    dlg.dismiss();
                    cb.accept(which);
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private static String yn(boolean b) {
        return b ? "oui" : "non";
    }

    private void toggle(String key, boolean value) {
        prefs.edit().putBoolean(key, value).apply();
    }

    private void showSettings() {
        final String[] shapes = {"Système", "Cercle", "Arrondi", "Carré arrondi", "Goutte", "Carré"};
        final String[] labels = {
                "Colonnes de l'accueil : " + homeCols,
                "Lignes de l'accueil : " + homeRows,
                "Colonnes du tiroir : " + drawerCols,
                "Taille des icônes : " + Math.round(iconScale * 100) + " %",
                "Forme des icônes : " + shapes[iconShape],
                "Icônes thématiques (Android 13+) : " + yn(themedIcons),
                "Noms sous les icônes : " + yn(showLabels),
                "Dock : " + (showDock ? "affiché" : "masqué"),
                "Barre de recherche : " + (showSearch ? "affichée" : "masquée"),
                "Indicateur de pages : " + (showDots ? "affiché" : "masqué"),
                "Barre d'état masquée : " + yn(hideStatus),
                "Pastilles de notification : " + yn(notifDots),
                "Double appui pour verrouiller : " + yn(dtapLock),
                "Disposition verrouillée : " + yn(lockLayout),
                "Applis masquées…",
                "Sauvegarder la disposition",
                "Restaurer une sauvegarde"
        };
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Paramètres du lanceur")
                .setItems(labels, (dlg, which) -> {
                    switch (which) {
                        case 0:
                            chooseNumber("Colonnes de l'accueil", new int[]{4, 5, 6}, homeCols, v -> {
                                homeCols = v;
                                prefs.edit().putInt("cols", v).apply();
                                applySettings();
                            });
                            break;
                        case 1:
                            chooseNumber("Lignes de l'accueil", new int[]{5, 6, 7}, homeRows, v -> {
                                homeRows = v;
                                prefs.edit().putInt("rows", v).apply();
                                applySettings();
                            });
                            break;
                        case 2:
                            chooseNumber("Colonnes du tiroir", new int[]{4, 5, 6}, drawerCols, v -> {
                                drawerCols = v;
                                prefs.edit().putInt("dcols", v).apply();
                                applySettings();
                            });
                            break;
                        case 3:
                            chooseNumber("Taille des icônes (%)", new int[]{80, 90, 100, 110, 120},
                                    Math.round(iconScale * 100), v -> {
                                        iconScale = v / 100f;
                                        prefs.edit().putInt("iscale", v).apply();
                                        applySettings();
                                    });
                            break;
                        case 4:
                            chooseOption("Forme des icônes", shapes, iconShape, v -> {
                                iconShape = v;
                                prefs.edit().putInt("shape", v).apply();
                                loadApps();
                                applySettings();
                            });
                            break;
                        case 5:
                            themedIcons = !themedIcons;
                            toggle("themed", themedIcons);
                            if (themedIcons && Build.VERSION.SDK_INT < 33) {
                                Toast.makeText(this, "Nécessite Android 13 ou plus", Toast.LENGTH_LONG).show();
                            }
                            loadApps();
                            applySettings();
                            break;
                        case 6:
                            showLabels = !showLabels;
                            toggle("labels", showLabels);
                            applySettings();
                            break;
                        case 7:
                            showDock = !showDock;
                            toggle("dockOn", showDock);
                            applySettings();
                            break;
                        case 8:
                            showSearch = !showSearch;
                            toggle("searchOn", showSearch);
                            applySettings();
                            break;
                        case 9:
                            showDots = !showDots;
                            toggle("dotsOn", showDots);
                            applySettings();
                            break;
                        case 10:
                            hideStatus = !hideStatus;
                            toggle("hideStatus", hideStatus);
                            applySystemUi();
                            applySettings();
                            break;
                        case 11:
                            notifDots = !notifDots;
                            toggle("notifDots", notifDots);
                            if (notifDots && !notifAccessGranted()) {
                                Toast.makeText(this, "Autorise l'accès aux notifications pour Pixel Launcher",
                                        Toast.LENGTH_LONG).show();
                                try {
                                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                                } catch (Exception ignored) {
                                }
                            }
                            applySettings();
                            break;
                        case 12:
                            dtapLock = !dtapLock;
                            toggle("dtap", dtapLock);
                            if (dtapLock) lockScreen();
                            applySettings();
                            break;
                        case 13:
                            lockLayout = !lockLayout;
                            toggle("lock", lockLayout);
                            applySettings();
                            break;
                        case 14:
                            showHiddenApps();
                            break;
                        case 15:
                            try {
                                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                                i.addCategory(Intent.CATEGORY_OPENABLE);
                                i.setType("application/json");
                                i.putExtra(Intent.EXTRA_TITLE, "pixel-launcher-sauvegarde.json");
                                startActivityForResult(i, REQ_BACKUP);
                            } catch (Exception e) {
                                Toast.makeText(this, "Impossible de créer le fichier", Toast.LENGTH_SHORT).show();
                            }
                            break;
                        default:
                            try {
                                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                                i.addCategory(Intent.CATEGORY_OPENABLE);
                                i.setType("*/*");
                                startActivityForResult(i, REQ_RESTORE);
                            } catch (Exception e) {
                                Toast.makeText(this, "Impossible d'ouvrir le sélecteur", Toast.LENGTH_SHORT).show();
                            }
                            break;
                    }
                })
                .show();
    }

    private void applySettings() {
        reflow();
        dock.setVisibility(showDock ? View.VISIBLE : View.GONE);
        searchSlot.setVisibility(showSearch ? View.VISIBLE : View.GONE);
        drawerGrid.setNumColumns(drawerCols);
        saveAll();
        refreshHome();
        filterDrawer(drawerSearch.getText().toString());
        ui.post(this::showSettings);
    }

    /** Replace les éléments qui ne tiennent plus dans la grille après un changement de taille. */
    private void reflow() {
        List<Item> bad = new ArrayList<>();
        for (Item it : items) {
            it.sx = Math.min(it.sx, homeCols);
            it.sy = Math.min(it.sy, homeRows);
            if (it.col + it.sx > homeCols || it.row + it.sy > homeRows) bad.add(it);
        }
        items.removeAll(bad);
        for (Item it : bad) {
            if (!placeItem(it) && it.widget) {
                try {
                    host.deleteAppWidgetId(it.widgetId);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private java.util.Set<String> hiddenSet() {
        java.util.Set<String> s = new java.util.HashSet<>();
        String v = prefs.getString("hidden", "");
        if (v != null && !v.isEmpty()) Collections.addAll(s, v.split(";"));
        return s;
    }

    private void saveHidden(java.util.Set<String> s) {
        prefs.edit().putString("hidden", TextUtils.join(";", s)).apply();
    }

    private void showHiddenApps() {
        final List<App> hid = new ArrayList<>();
        java.util.Set<String> hs = hiddenSet();
        for (App a : apps) if (hs.contains(a.key())) hid.add(a);
        if (hid.isEmpty()) {
            Toast.makeText(this, "Aucune appli masquée", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] names = new String[hid.size()];
        final boolean[] checked = new boolean[hid.size()];
        for (int i = 0; i < hid.size(); i++) {
            names[i] = hid.get(i).label;
            checked[i] = true;
        }
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Applis masquées (décoche pour réafficher)")
                .setMultiChoiceItems(names, checked, (dlg, i, c) -> checked[i] = c)
                .setPositiveButton("OK", (dlg, w) -> {
                    java.util.Set<String> s = hiddenSet();
                    for (int i = 0; i < hid.size(); i++) {
                        if (!checked[i]) s.remove(hid.get(i).key());
                    }
                    saveHidden(s);
                    filterDrawer(drawerSearch.getText().toString());
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void renameApp(final App a) {
        final EditText et = new EditText(this);
        et.setText(a.label);
        et.setSelectAllOnFocus(true);
        et.setSingleLine(true);
        et.setTextColor(Color.WHITE);
        et.setPadding(dp(20), dp(12), dp(20), dp(12));
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Renommer")
                .setView(et)
                .setPositiveButton("OK", (dlg, w) -> {
                    String n = et.getText().toString().trim();
                    SharedPreferences.Editor e = prefs.edit();
                    if (n.isEmpty()) e.remove("name_" + a.key());
                    else e.putString("name_" + a.key(), n);
                    e.apply();
                    loadApps();
                })
                .setNegativeButton("Annuler", null)
                .show();
    }

    private void resizeWidget(final Item it) {
        chooseNumber("Largeur (cases)", range(homeCols), it.sx, w ->
                chooseNumber("Hauteur (cases)", range(homeRows), it.sy, h -> {
                    int[] s = nearestFree(it.page, Math.min(it.col, homeCols - w),
                            Math.min(it.row, homeRows - h), w, h, it);
                    if (s == null) {
                        Toast.makeText(this, "Pas assez de place ici", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    it.sx = w;
                    it.sy = h;
                    it.col = s[0];
                    it.row = s[1];
                    saveAll();
                    refreshHome();
                }));
    }

    private void updateSuggestions(boolean show) {
        suggestRow.removeAllViews();
        if (!show) {
            suggestBox.setVisibility(View.GONE);
            return;
        }
        java.util.Set<String> hs = hiddenSet();
        final Map<String, Integer> counts = new HashMap<>();
        List<App> sorted = new ArrayList<>();
        for (App a : apps) {
            int c = prefs.getInt("cnt_" + a.key(), 0);
            if (c > 0 && !hs.contains(a.key())) {
                counts.put(a.key(), c);
                sorted.add(a);
            }
        }
        Collections.sort(sorted, new Comparator<App>() {
            @Override
            public int compare(App x, App y) {
                return counts.get(y.key()) - counts.get(x.key());
            }
        });
        if (sorted.isEmpty()) {
            suggestBox.setVisibility(View.GONE);
            return;
        }
        suggestBox.setVisibility(View.VISIBLE);
        int n = Math.min(drawerCols, sorted.size());
        for (int i = 0; i < drawerCols; i++) {
            if (i < n) {
                suggestRow.addView(makeCell(sorted.get(i), true, true),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            } else {
                suggestRow.addView(new View(this),
                        new LinearLayout.LayoutParams(0, 1, 1f));
            }
        }
    }

    // ------------------------------------------------------------------ sauvegarde / restauration

    private String buildBackup() throws Exception {
        JSONObject o = new JSONObject();
        JSONArray arr = new JSONArray();
        for (Item it : items) {
            if (it.widget) continue; // un widget est lié à ce téléphone : non restaurable
            JSONObject j = new JSONObject();
            j.put("k", it.key);
            j.put("p", it.page);
            j.put("c", it.col);
            j.put("r", it.row);
            arr.put(j);
        }
        o.put("items", arr);
        o.put("pages", pageCount);
        o.put("dock", TextUtils.join(";", dockKeys));
        o.put("hidden", prefs.getString("hidden", ""));
        o.put("cols", homeCols);
        o.put("rows", homeRows);
        o.put("dcols", drawerCols);
        o.put("iscale", Math.round(iconScale * 100));
        o.put("labels", showLabels);
        return o.toString(2);
    }

    private void writeBackup(final Uri uri) {
        final String json;
        try {
            json = buildBackup();
        } catch (Exception e) {
            return;
        }
        io.execute(() -> {
            try {
                java.io.OutputStream os = getContentResolver().openOutputStream(uri);
                os.write(json.getBytes("UTF-8"));
                os.close();
                ui.post(() -> Toast.makeText(this, "Disposition sauvegardée", Toast.LENGTH_SHORT).show());
            } catch (Exception e) {
                ui.post(() -> Toast.makeText(this, "Échec de la sauvegarde", Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void readBackup(final Uri uri) {
        io.execute(() -> {
            try {
                InputStream in = getContentResolver().openInputStream(uri);
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                in.close();
                final String json = bos.toString("UTF-8");
                ui.post(() -> applyBackup(json));
            } catch (Exception e) {
                ui.post(() -> Toast.makeText(this, "Fichier illisible", Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void applyBackup(String json) {
        try {
            JSONObject o = new JSONObject(json);
            for (Item it : new ArrayList<>(items)) removeItem(it);
            JSONArray arr = o.getJSONArray("items");
            for (int i = 0; i < arr.length(); i++) {
                JSONObject j = arr.getJSONObject(i);
                Item it = new Item();
                it.key = j.getString("k");
                it.page = j.optInt("p", 0);
                it.col = j.optInt("c", 0);
                it.row = j.optInt("r", 0);
                items.add(it);
            }
            pageCount = Math.max(1, Math.min(MAX_PAGES, o.optInt("pages", 1)));
            dockKeys.clear();
            String d = o.optString("dock", "");
            if (!d.isEmpty()) Collections.addAll(dockKeys, d.split(";"));
            homeCols = o.optInt("cols", homeCols);
            homeRows = o.optInt("rows", homeRows);
            drawerCols = o.optInt("dcols", drawerCols);
            iconScale = o.optInt("iscale", Math.round(iconScale * 100)) / 100f;
            showLabels = o.optBoolean("labels", showLabels);
            prefs.edit().putString("hidden", o.optString("hidden", ""))
                    .putInt("cols", homeCols).putInt("rows", homeRows).putInt("dcols", drawerCols)
                    .putInt("iscale", Math.round(iconScale * 100)).putBoolean("labels", showLabels).apply();
            applySettings();
            Toast.makeText(this, "Disposition restaurée (les widgets sont à remettre)", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Sauvegarde invalide", Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------------ tiroir

    private void filterDrawer(String query) {
        filtered.clear();
        String q = query.trim().toLowerCase(Locale.getDefault());
        java.util.Set<String> hidden = hiddenSet();
        for (App a : apps) {
            boolean match = q.isEmpty() || a.label.toLowerCase(Locale.getDefault()).contains(q);
            if (!match) continue;
            if (q.isEmpty() && hidden.contains(a.key())) continue;
            filtered.add(a);
        }
        drawerAdapter.notifyDataSetChanged();
        updateSuggestions(q.isEmpty());
    }

    private void openDrawer(boolean focusSearch) {
        if (drawerOpen) {
            if (focusSearch) showKeyboard();
            return;
        }
        drawerOpen = true;
        filterDrawer(drawerSearch.getText().toString());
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
                    public boolean onDoubleTap(MotionEvent e) {
                        if (dtapLock && !drawerOpen && !feedOpen && drag == null
                                && isEmptyHomeSpot(e.getRawX(), e.getRawY())) {
                            lockScreen();
                            return true;
                        }
                        return false;
                    }

                    @Override
                    public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                        if (e1 == null || e2 == null) return false;
                        float dy = e2.getY() - e1.getY();
                        float dx = e2.getX() - e1.getX();
                        if (Math.abs(dx) > Math.abs(dy) * 1.5f) {
                            if (!drawerOpen && !feedOpen && downPagerX == 0
                                    && dx > dp(80) && vx > 600) {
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
        lastX = ev.getRawX();
        lastY = ev.getRawY();
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            lastDownTime = ev.getDownTime();
            downAtTop = drawerOpen && drawerAtTop();
            downPagerX = pager.getScrollX();
        }
        if (drag != null) {
            if (action == MotionEvent.ACTION_MOVE) {
                updateDrag(lastX, lastY);
            } else if (action == MotionEvent.ACTION_UP) {
                endDrag(lastX, lastY, true);
            } else if (action == MotionEvent.ACTION_CANCEL) {
                endDrag(lastX, lastY, false);
            }
            return true;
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
        prefs.edit().putInt("cnt_" + a.key(), prefs.getInt("cnt_" + a.key(), 0) + 1).apply();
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

    private void showMenu(View anchor, final App a, final Item item) {
        final String k = a.key();
        PopupMenu menu = new PopupMenu(this, anchor);
        Menu m = menu.getMenu();
        final List<ShortcutInfo> shortcuts = appShortcuts(a.cn.getPackageName());
        for (int i = 0; i < shortcuts.size(); i++) {
            CharSequence lbl = shortcuts.get(i).getShortLabel();
            m.add(0, 100 + i, -10 + i, lbl == null ? "Raccourci" : lbl);
        }
        if (item != null) {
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
        m.add(0, 9, 4, hiddenSet().contains(k) ? "Afficher dans le tiroir" : "Masquer dans le tiroir");
        m.add(0, 10, 4, "Renommer");
        m.add(0, 7, 4, "Changer l'icône");
        if (prefs.getString("icon_" + k, null) != null) {
            m.add(0, 8, 5, "Rétablir l'icône d'origine");
        }
        menu.setOnMenuItemClickListener(mi -> {
            if (mi.getItemId() >= 100) {
                try {
                    LauncherApps la = (LauncherApps) getSystemService(LAUNCHER_APPS_SERVICE);
                    la.startShortcut(shortcuts.get(mi.getItemId() - 100), null, null);
                } catch (Exception e) {
                    Toast.makeText(this, "Impossible de lancer ce raccourci", Toast.LENGTH_SHORT).show();
                }
                return true;
            }
            switch (mi.getItemId()) {
                case 1: {
                    Item it = new Item();
                    it.key = k;
                    if (!placeItem(it)) {
                        Toast.makeText(this, "L'écran d'accueil est plein", Toast.LENGTH_SHORT).show();
                        return true;
                    }
                    break;
                }
                case 2:
                    removeItem(item);
                    break;
                case 3:
                    if (dockKeys.size() >= MAX_DOCK) {
                        Toast.makeText(this, "Le dock est plein", Toast.LENGTH_SHORT).show();
                        return true;
                    }
                    dockKeys.add(k);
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
                case 9: {
                    java.util.Set<String> hs = hiddenSet();
                    if (!hs.remove(k)) hs.add(k);
                    saveHidden(hs);
                    filterDrawer(drawerSearch.getText().toString());
                    return true;
                }
                case 10:
                    renameApp(a);
                    return true;
                case 7:
                    chooseIconImage(k);
                    return true;
                case 8:
                    prefs.edit().remove("icon_" + k).apply();
                    loadApps();
                    return true;
                default:
                    return false;
            }
            saveAll();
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
