package com.ocity.mapmaker;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * 星图地图工坊：独立的地图生成与手绘工具。
 */
public class MainActivity extends Activity {

    private MapView mapView;
    private TextView statusView;
    private final List<Button> brushButtons = new ArrayList<Button>();
    private static final int REQ_IMPORT = 1001;

    // 最近一次生成参数
    private long lastSeed = 1;
    private float lastW = 1024f, lastH = 1024f, lastSea = 0.58f;
    private float lastFrag = 0.5f;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(244, 241, 232));

        // 标题栏
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackgroundColor(Color.rgb(46, 93, 69));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), 0, dp(6), 0);

        TextView title = new TextView(this);
        title.setText("星图地图工坊");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        bar.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        Button gen = barButton("生成地图");
        gen.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showGenerateDialog(); }
        });
        bar.addView(gen);
        Button more = barButton("⋯");
        more.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showMoreMenu(); }
        });
        bar.addView(more);
        root.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(50)));

        // 画布
        mapView = new MapView(this);
        root.addView(mapView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 状态栏
        statusView = new TextView(this);
        statusView.setTextColor(Color.rgb(80, 80, 80));
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        statusView.setPadding(dp(12), dp(4), dp(12), dp(4));
        statusView.setSingleLine(true);
        root.addView(statusView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 笔刷行
        HorizontalScrollView hs1 = new HorizontalScrollView(this);
        hs1.setHorizontalScrollBarEnabled(false);
        LinearLayout brushes = new LinearLayout(this);
        brushes.setOrientation(LinearLayout.HORIZONTAL);
        brushes.setPadding(dp(8), dp(6), dp(8), dp(2));
        hs1.addView(brushes);
        root.addView(hs1, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addBrush(brushes, "平移", MapView.BRUSH_PAN);
        addBrush(brushes, "陆地", MapView.BRUSH_LAND);
        addBrush(brushes, "海洋", MapView.BRUSH_SEA);
        addBrush(brushes, "河流", MapView.BRUSH_RIVER);
        addBrush(brushes, "国界", MapView.BRUSH_BORDER);
        addBrush(brushes, "山脉", MapView.BRUSH_MOUNTAIN);
        addBrush(brushes, "城市", MapView.BRUSH_CITY);
        addBrush(brushes, "标注", -1);

        // 动作行
        HorizontalScrollView hs2 = new HorizontalScrollView(this);
        hs2.setHorizontalScrollBarEnabled(false);
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(dp(8), dp(2), dp(8), dp(8));
        hs2.addView(actions);
        root.addView(hs2, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addAction(actions, "撤销", new Runnable() {
            public void run() { mapView.undo(); updateStatus(); }
        });
        addAction(actions, "重做", new Runnable() {
            public void run() { mapView.redo(); updateStatus(); }
        });
        addAction(actions, "等高线", new Runnable() {
            public void run() { mapView.toggleContours(); updateStatus(); }
        });
        addAction(actions, "国界线", new Runnable() {
            public void run() { mapView.toggleBorders(); updateStatus(); }
        });
        addAction(actions, "复位", new Runnable() {
            public void run() { mapView.resetView(); updateStatus(); }
        });
        addAction(actions, "导出PNG", new Runnable() {
            public void run() { exportPng(); }
        });
        addAction(actions, "保存工程", new Runnable() {
            public void run() { saveProject(); }
        });
        addAction(actions, "导入工程", new Runnable() {
            public void run() { importProject(); }
        });
        addAction(actions, "示例", new Runnable() {
            public void run() { mapView.loadSample(); updateStatus(); }
        });
        addAction(actions, "清空", new Runnable() {
            public void run() {
                confirmDialog("清空画布", "确定清空当前地图吗？", new Runnable() {
                    public void run() { mapView.clear(); updateStatus(); }
                });
            }
        });

        setContentView(root);

        lastSeed = (System.currentTimeMillis() & 0x7FFFFFFFL);
        if (lastSeed == 0) lastSeed = 1;
        mapView.generateWithSeed(lastSeed, lastW, lastH, lastSea, lastFrag);
        updateStatus();
    }

    private Button barButton(String t) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setPadding(dp(10), 0, dp(10), 0);
        b.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return b;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    private void addBrush(LinearLayout bar, String text, final int id) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setMinWidth(0);
        b.setMinHeight(0);
        b.setPadding(dp(13), 0, dp(13), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
        lp.setMargins(dp(3), 0, dp(3), 0);
        b.setLayoutParams(lp);
        b.setTag(id);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (id < 0) { promptLabel(); }
                else { mapView.setBrush(id); }
                refreshBrushHighlight();
            }
        });
        bar.addView(b);
        brushButtons.add(b);
    }

    private void addAction(LinearLayout bar, String text, final Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setMinWidth(0);
        b.setMinHeight(0);
        b.setPadding(dp(12), 0, dp(12), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
        lp.setMargins(dp(3), 0, dp(3), 0);
        b.setLayoutParams(lp);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { action.run(); }
        });
        bar.addView(b);
    }

    private void refreshBrushHighlight() {
        String name = mapView.brushName();
        for (Button b : brushButtons) {
            int id = (Integer) b.getTag();
            boolean active = id >= 0 && (b.getText().toString().equals(name)
                    || (id == MapView.BRUSH_BORDER && name.equals("国界"))
                    || (id == MapView.BRUSH_PAN && name.equals("平移")));
            GradientDrawable gd = new GradientDrawable();
            if (active) {
                gd.setColor(Color.rgb(46, 93, 69));
                gd.setCornerRadius(dp(8));
                b.setTextColor(Color.WHITE);
            } else {
                gd.setColor(Color.rgb(232, 227, 214));
                gd.setCornerRadius(dp(8));
                b.setTextColor(Color.rgb(70, 70, 70));
            }
            b.setBackground(gd);
        }
    }

    private void updateStatus() {
        float ratio = mapView.getSeaRatio();
        String info = "种子 " + mapView.getSeed()
                + "  |  " + fmt(mapView.getWorldW()) + "×" + fmt(mapView.getWorldH()) + " km"
                + "  |  海 " + Math.round(ratio * 100) + "%"
                + " 离散 " + Math.round(mapView.getFragment() * 100) + "%"
                + "  |  等高线" + (mapView.isShowContours() ? "开" : "关")
                + " 国界" + (mapView.isShowBorders() ? "开" : "关")
                + "  |  " + mapView.brushName();
        statusView.setText(info);
        refreshBrushHighlight();
    }

    private String fmt(float v) {
        if (v >= 1000f) return String.format("%.1f", v / 1000f) + "k";
        return String.valueOf(Math.round(v));
    }

    // ================= 生成对话框 =================

    private void showGenerateDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(4));

        final EditText seedField = new EditText(this);
        seedField.setInputType(InputType.TYPE_CLASS_NUMBER);
        seedField.setText(String.valueOf(lastSeed));
        labeled(box, "种子", seedField);
        addHelp(box, "相同种子 + 相同参数 = 完全相同的地图");

        final EditText wField = new EditText(this);
        wField.setInputType(InputType.TYPE_CLASS_NUMBER);
        wField.setText(String.valueOf(Math.round(lastW)));
        labeled(box, "宽 (km)", wField);

        final EditText hField = new EditText(this);
        hField.setInputType(InputType.TYPE_CLASS_NUMBER);
        hField.setText(String.valueOf(Math.round(lastH)));
        labeled(box, "高 (km)", hField);

        addHelp(box, "参考：1024 小世界 · 40000 洲级 · 40075 地球周长 · 12742 地球直径");

        // 海陆比
        final SeekBar seaBar = new SeekBar(this);
        seaBar.setMax(77);   // 0.15 ~ 0.92
        seaBar.setProgress(Math.round((lastSea - 0.15f) / 0.77f * 77));
        final TextView seaLabel = new TextView(this);
        seaLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        seaLabel.setText("海洋占比：" + Math.round(lastSea * 100) + "%");
        seaBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                float v = 0.15f + p / 77f * 0.77f;
                seaLabel.setText("海洋占比：" + Math.round(v * 100) + "%"
                        + (Math.abs(v - 0.71f) < 0.02f ? "（地球）" : ""));
            }
            public void onStartTrackingTouch(SeekBar sb) { }
            public void onStopTrackingTouch(SeekBar sb) { }
        });
        LinearLayout seaRow = new LinearLayout(this);
        seaRow.setOrientation(LinearLayout.VERTICAL);
        seaRow.addView(seaLabel);
        seaRow.addView(seaBar);
        box.addView(seaRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 离散度
        final SeekBar fragBar = new SeekBar(this);
        fragBar.setMax(100);
        fragBar.setProgress(Math.round(lastFrag * 100));
        final TextView fragLabel = new TextView(this);
        fragLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        fragLabel.setText(fragText(lastFrag));
        fragBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                fragLabel.setText(fragText(p / 100f));
            }
            public void onStartTrackingTouch(SeekBar sb) { }
            public void onStopTrackingTouch(SeekBar sb) { }
        });
        LinearLayout fragRow = new LinearLayout(this);
        fragRow.setOrientation(LinearLayout.VERTICAL);
        fragRow.addView(fragLabel);
        fragRow.addView(fragBar);
        box.addView(fragRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 预设
        LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        presets.setPadding(0, dp(6), 0, 0);
        addPreset(presets, "整块大陆", 4000, 3000, 0.42f, 0.10f, wField, hField, seaBar, seaLabel, fragBar, fragLabel);
        addPreset(presets, "群岛", 4000, 4000, 0.68f, 0.85f, wField, hField, seaBar, seaLabel, fragBar, fragLabel);
        addPreset(presets, "地球", 40075, 20000, 0.71f, 0.45f, wField, hField, seaBar, seaLabel, fragBar, fragLabel);
        box.addView(presets);

        addHelp(box, "离散度：0 = 少数整块大陆，100% = 满图碎岛。行星尺寸下 1 格约几十~上百 km，细节请放大后手绘补。");

        AlertDialog dlg = builder()
                .setTitle("生成地图")
                .setView(scrolled(box))
                .setPositiveButton("生成", (d, w) -> {
                    long seed;
                    try {
                        seed = Long.parseLong(seedField.getText().toString().trim());
                    } catch (Exception e) { seed = lastSeed; }
                    float ww = parseFloat(wField.getText().toString(), lastW);
                    float hh = parseFloat(hField.getText().toString(), lastH);
                    float sea = 0.15f + seaBar.getProgress() / 77f * 0.77f;
                    float frag = fragBar.getProgress() / 100f;
                    if (ww > 40075f || hh > 40075f) {
                        Toast.makeText(this, "尺寸已超出行星级别，按上限生成", Toast.LENGTH_LONG).show();
                        ww = Math.min(ww, 40075f);
                        hh = Math.min(hh, 40075f);
                    }
                    lastSeed = seed; lastW = ww; lastH = hh; lastSea = sea; lastFrag = frag;
                    mapView.generateWithSeed(seed, ww, hh, sea, frag);
                    updateStatus();
                    Toast.makeText(this, "已生成 " + fmt(ww) + "×" + fmt(hh) + " km 地图（种子 " + seed + "）",
                            Toast.LENGTH_LONG).show();
                })
                .setNeutralButton("随机种子", null)
                .setNegativeButton("取消", null)
                .show();
        // 随机种子：只填入种子输入框，不关闭对话框（左下角按钮）
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            long rs = (System.nanoTime() & 0x7FFFFFFFL);
            if (rs == 0) rs = 1;
            seedField.setText(String.valueOf(rs));
        });
    }

    private String fragText(float f) {
        if (f < 0.2f) return "离散度：" + Math.round(f * 100) + "%（整块大陆）";
        if (f < 0.45f) return "离散度：" + Math.round(f * 100) + "%（少块大陆）";
        if (f < 0.7f) return "离散度：" + Math.round(f * 100) + "%（大陆+群岛）";
        return "离散度：" + Math.round(f * 100) + "%（破碎群岛）";
    }

    private void addPreset(LinearLayout row, String name, final int w, final int h,
                           final float sea, final float frag,
                           final EditText wf, final EditText hf,
                           final SeekBar seaBar, final TextView seaLabel,
                           final SeekBar fragBar, final TextView fragLabel) {
        Button b = new Button(this);
        b.setText(name);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setMinWidth(0); b.setMinHeight(0);
        b.setPadding(dp(8), 0, dp(8), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, dp(36), 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        b.setLayoutParams(lp);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                wf.setText(String.valueOf(w));
                hf.setText(String.valueOf(h));
                seaBar.setProgress(Math.round((sea - 0.15f) / 0.77f * 77));
                seaLabel.setText("海洋占比：" + Math.round(sea * 100) + "%"
                        + (Math.abs(sea - 0.71f) < 0.02f ? "（地球）" : ""));
                fragBar.setProgress(Math.round(frag * 100));
                fragLabel.setText(fragText(frag));
            }
        });
        row.addView(b);
    }

    private LinearLayout scrolled(View content) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        sv.addView(content);
        wrap.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(380)));
        return wrap;
    }

    private void labeled(LinearLayout box, String label, EditText field) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTextColor(Color.rgb(90, 90, 90));
        tv.setPadding(0, dp(8), 0, 0);
        box.addView(tv);
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        box.addView(field, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void addHelp(LinearLayout box, String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTextColor(Color.rgb(130, 130, 130));
        tv.setPadding(0, dp(5), 0, dp(2));
        box.addView(tv);
    }

    private float parseFloat(String s, float def) {
        try { return Math.max(64f, Float.parseFloat(s.trim())); }
        catch (Exception e) { return def; }
    }

    private void showMoreMenu() {
        String[] items = {"当前尺寸说明", "导出 PNG", "保存工程", "导入工程", "示例地图", "关于"};
        builder()
                .setTitle("更多")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0: {
                            int gw = 512;
                            float cell = mapView.getWorldW() / gw;
                            Toast.makeText(this, "网格长边 512 格，1 格 ≈ "
                                    + String.format("%.1f", cell) + " km（双指放大查看细节）",
                                    Toast.LENGTH_LONG).show();
                            break;
                        }
                        case 1: exportPng(); break;
                        case 2: saveProject(); break;
                        case 3: importProject(); break;
                        case 4: mapView.loadSample(); updateStatus(); break;
                        case 5: about(); break;
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void about() {
        builder()
                .setTitle("星图地图工坊 v1.6")
                .setMessage("独立的地图生成器（非原 App 代码，为按功能说明的重新实现）。\n\n"
                        + "· 地形：种子噪声（fBm + 域扭曲），同种子同结果\n"
                        + "· 离散度：控制大陆被海洋切开的程度（0 整块 ~ 1 群岛）\n"
                        + "· 海陆比：可调海洋占比，地球约 71%\n"
                        + "· 国界：地势加权区域扩散，山脉为屏障，临河处沿河划界\n"
                        + "· 等高线：Marching Squares，每 5 条加粗为计曲线\n"
                        + "· 尺寸：世界坐标为公里，长边 512 格，可生成行星尺度\n"
                        + "· 手绘：陆地/海洋/河流/国界/山脉/城市/标注\n"
                        + "· 双指缩放平移，导出 4096px PNG，工程可存为 JSON")
                .setPositiveButton("好", null)
                .show();
    }

    private void confirmDialog(String title, String msg, final Runnable onOk) {
        builder()
                .setTitle(title)
                .setMessage(msg)
                .setPositiveButton("确定", (d, w) -> onOk.run())
                .setNegativeButton("取消", null)
                .show();
    }

    private void promptLabel() {
        final EditText et = new EditText(this);
        et.setHint("输入地名 / 标注文字");
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(et, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        builder()
                .setTitle("添加标注")
                .setMessage("确定后点地图任意位置放置。")
                .setView(box)
                .setPositiveButton("确定", (d, w) -> {
                    String t = et.getText().toString().trim();
                    if (t.isEmpty()) t = "无标题";
                    mapView.startPlaceLabel(t);
                    updateStatus();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private AlertDialog.Builder builder() {
        return new AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert);
    }

    // ================= 导入导出 =================

    private void exportPng() {
        try {
            Bitmap bmp = mapView.renderToBitmap();
            String displayName = "map_" + mapView.getSeed() + "_" + System.currentTimeMillis() + ".png";
            String location;
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues values = new android.content.ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, displayName);
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                values.put(MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/星图地图工坊");
                Uri uri = getContentResolver().insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new IOException("无法创建图片");
                java.io.OutputStream os = getContentResolver().openOutputStream(uri);
                bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
                os.close();
                location = "相册 / Pictures/星图地图工坊/" + displayName;
            } else {
                File dir = new File(getExternalFilesDir(Environment.DIRECTORY_PICTURES),
                        "星图地图工坊");
                if (!dir.exists()) dir.mkdirs();
                File out = new File(dir, displayName);
                FileOutputStream fos = new FileOutputStream(out);
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
                fos.close();
                location = out.getAbsolutePath();
            }
            Toast.makeText(this, "已导出 " + bmp.getWidth() + "×" + bmp.getHeight()
                    + "：" + location, Toast.LENGTH_LONG).show();
        } catch (Throwable e) {
            Toast.makeText(this, "导出失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private File getProjectDir() {
        File dir = new File(getFilesDir(), "projects");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private void saveProject() {
        try {
            String json = mapView.toJson();
            File out = new File(getProjectDir(), "map_" + mapView.getSeed()
                    + "_" + System.currentTimeMillis() + ".json");
            FileOutputStream fos = new FileOutputStream(out);
            fos.write(json.getBytes("UTF-8"));
            fos.close();
            Toast.makeText(this, "已保存：" + out.getName()
                    + "（" + (json.length() / 1024) + " KB）", Toast.LENGTH_LONG).show();
        } catch (Throwable e) {
            Toast.makeText(this, "保存失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void importProject() {
        File dir = getProjectDir();
        File[] files = dir.listFiles();
        List<String> names = new ArrayList<String>();
        if (files != null) {
            for (File f : files) if (f.getName().endsWith(".json")) names.add(f.getName());
        }
        final List<File> list = new ArrayList<File>();
        if (files != null) {
            for (File f : files) if (f.getName().endsWith(".json")) list.add(f);
        }
        List<String> items = new ArrayList<String>(names);
        items.add("从文件选择…");
        final ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
                android.R.layout.simple_list_item_1, items);
        builder()
                .setTitle("导入工程")
                .setAdapter(adapter, (d, which) -> {
                    if (which == items.size() - 1) {
                        Intent intent = new Intent("android.intent.action.OPEN_DOCUMENT");
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType("*/*");
                        startActivityForResult(intent, REQ_IMPORT);
                    } else {
                        File f = list.get(which);
                        try {
                            byte[] buf = new byte[(int) f.length()];
                            java.io.FileInputStream fis = new java.io.FileInputStream(f);
                            int total = 0, n;
                            while (total < buf.length
                                    && (n = fis.read(buf, total, buf.length - total)) > 0) {
                                total += n;
                            }
                            fis.close();
                            if (mapView.fromJson(new String(buf, "UTF-8"))) {
                                updateStatus();
                                Toast.makeText(this, "已导入：" + f.getName(),
                                        Toast.LENGTH_SHORT).show();
                            } else {
                                Toast.makeText(this, "工程文件格式无效", Toast.LENGTH_SHORT).show();
                            }
                        } catch (Throwable e) {
                            Toast.makeText(this, "导入失败：" + e.getMessage(),
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_IMPORT && resultCode == RESULT_OK && data != null) {
            try {
                InputStream is = getContentResolver().openInputStream(data.getData());
                byte[] buf = new byte[16 * 1024 * 1024];
                int total = 0, n;
                while (total < buf.length && (n = is.read(buf, total, buf.length - total)) > 0) {
                    total += n;
                }
                is.close();
                if (mapView.fromJson(new String(buf, 0, total, "UTF-8"))) {
                    updateStatus();
                    Toast.makeText(this, "已导入工程文件", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "工程文件格式无效", Toast.LENGTH_SHORT).show();
                }
            } catch (Throwable e) {
                Toast.makeText(this, "导入失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }
}
