package com.ocity.mapmaker;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.Base64;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * 地图画布。世界坐标单位 = 公里（km），高度场网格 GWxGH（长边 512）。
 * 国界：地势加权 Dijkstra 区域扩散（山脉为天然屏障，边界落到山脊/高地）
 *      + 河流吸附（端点邻河的边界段改走河道）。
 * 支持：种子生成、海陆比、任意尺寸（含行星级）、双指缩放/平移、
 *      手绘笔刷、撤销/重做、PNG 导出、JSON 工程。
 * 屏幕与导出共用同一世界空间渲染路径（缩放画布），文字随地图缩放。
 */
public class MapView extends View {

    public static final int BRUSH_LAND = 0;
    public static final int BRUSH_SEA = 1;
    public static final int BRUSH_RIVER = 2;
    public static final int BRUSH_BORDER = 3;
    public static final int BRUSH_MOUNTAIN = 4;
    public static final int BRUSH_CITY = 5;
    public static final int BRUSH_PAN = 6;

    private static final float SEA_LEVEL = 0.38f;
    private static final float CONTOUR_STEP = 0.06f;
    private static final int MAX_UNDO = 8;
    private static final int LONG_GRID = 512;
    private static final int MAX_EXPORT = 4096;
    private static final float MAX_ZOOM = 30f;

    // ---- 世界参数 ----
    private float worldW = 1024f, worldH = 1024f;
    private float seaRatio = 0.58f;
    private int GW = 512, GH = 512;
    private float U = 1f;   // 尺寸系数 = worldW / 1024

    // ---- 视口 ----
    private float camX = 512f, camY = 512f;
    private float zoom = 1f;

    private int brush = BRUSH_PAN;
    private boolean placingLabel = false;
    private String pendingLabelText = null;

    private float[][] height = new float[GW][GH];
    private List<City> cities = new ArrayList<City>();
    private List<Label> labels = new ArrayList<Label>();
    private List<RiverPath> rivers = new ArrayList<RiverPath>();
    private List<BorderPath> borders = new ArrayList<BorderPath>();
    private List<MountainRange> mountains = new ArrayList<MountainRange>();
    private List<float[]> states = new ArrayList<float[]>();
    private float fragment = 0.5f;   // 离散度 0=整块大陆 1=碎成群岛
    // 陆地连通块（生成后计算，用于把国家分散到各块陆地上）
    private int[] landComp = new int[0];
    private float[][] landCompInfo = new float[0][4];   // {id, 面积, 质心gx, 质心gy}

    private List<String> undoStack = new ArrayList<String>();
    private List<String> redoStack = new ArrayList<String>();
    private boolean suppressUndo = false;

    // ---- 计算结果 ----
    private Path terrainBorderPath = new Path();
    private Path riverBorderPath = new Path();
    private Path coastlinePath = new Path();
    private List<Contour> contours = new ArrayList<Contour>();
    private boolean sceneDirty = true;
    private Bitmap terrainCache;
    private boolean terrainDirty = true;

    // ---- 触控 ----
    private float lastX, lastY;
    private boolean dragging = false;
    private boolean pinching = false;
    private float pinchStartDist, pinchStartZoom;
    private int currentRiverIndex = -1;
    private int currentBorderIndex = -1;
    private int currentMountainIndex = -1;

    // ---- 画笔（宽度均为世界单位，由画布缩放处理） ----
    private Paint riverPaint, borderPaint, riverBorderPaint, mountainPaint,
            cityDotPaint, cityRingPaint, labelPaint, labelBgPaint, starPaint;
    private Paint contourMinorPaint, contourMajorPaint, coastPaint, coastGlowPaint;

    private final Random rnd = new Random();
    private long seed = 1;
    private boolean showContours = true;
    private boolean showBorders = true;

    private static final String[] COUNTRY_NAMES = {"森邻", "青岚", "云溪", "石桥", "白桦",
            "南湾", "北岭", "星辰", "雾港", "松林", "月泉", "碧野", "望海", "岚川"};
    private static final String[] CITY_PRE = {"森邻", "青岚", "云溪", "石桥", "白桦", "南湾",
            "北岭", "星辰", "雾港", "溪谷", "望海", "松林", "月泉", "碧野"};
    private static final String[] CITY_SUF = {"镇", "城", "港", "村", "堡"};
    private static final String[] REGION_NAMES = {"青岚原", "雾泽", "星陨谷", "碧风湾",
            "石林", "云梦泽", "落霞岭"};

    private static class Contour {
        Path path; boolean major;
        Contour(Path p, boolean m) { path = p; major = m; }
    }

    public MapView(Context context) {
        super(context);
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
        initPaints();
    }

    private void initPaints() {
        float sw = 1f * U; // 基础宽度系数（世界单位）

        riverPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        riverPaint.setColor(Color.rgb(64, 124, 176));
        riverPaint.setStyle(Paint.Style.STROKE);
        riverPaint.setStrokeCap(Paint.Cap.ROUND);
        riverPaint.setStrokeJoin(Paint.Join.ROUND);

        borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        borderPaint.setColor(Color.rgb(122, 64, 58));
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeCap(Paint.Cap.ROUND);

        riverBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        riverBorderPaint.setColor(Color.rgb(66, 106, 170));
        riverBorderPaint.setStyle(Paint.Style.STROKE);
        riverBorderPaint.setStrokeCap(Paint.Cap.ROUND);
        riverBorderPaint.setStrokeJoin(Paint.Join.ROUND);

        mountainPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        mountainPaint.setColor(Color.rgb(112, 94, 78));
        mountainPaint.setStyle(Paint.Style.STROKE);
        mountainPaint.setStrokeCap(Paint.Cap.ROUND);

        cityDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        cityDotPaint.setColor(Color.rgb(55, 55, 55));
        cityRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        cityRingPaint.setColor(Color.rgb(250, 247, 236));
        starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        starPaint.setColor(Color.rgb(196, 64, 52));

        labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        labelPaint.setColor(Color.rgb(40, 40, 40));
        labelPaint.setTypeface(Typeface.DEFAULT_BOLD);
        labelBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        labelBgPaint.setColor(Color.argb(195, 255, 252, 240));

        contourMinorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        contourMinorPaint.setStyle(Paint.Style.STROKE);
        contourMinorPaint.setColor(Color.argb(120, 80, 95, 60));
        contourMajorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        contourMajorPaint.setStyle(Paint.Style.STROKE);
        contourMajorPaint.setColor(Color.argb(190, 66, 78, 46));

        coastGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        coastGlowPaint.setStyle(Paint.Style.STROKE);
        coastGlowPaint.setColor(Color.argb(80, 255, 255, 240));
        coastGlowPaint.setStrokeJoin(Paint.Join.ROUND);
        coastGlowPaint.setStrokeCap(Paint.Cap.ROUND);
        coastPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        coastPaint.setStyle(Paint.Style.STROKE);
        coastPaint.setColor(Color.rgb(40, 84, 72));
        coastPaint.setStrokeJoin(Paint.Join.ROUND);
        coastPaint.setStrokeCap(Paint.Cap.ROUND);
    }

    // ================= 公共 API =================

    public void setBrush(int b) { brush = b; placingLabel = false; }

    public String brushName() {
        if (placingLabel) return "标注(点击放置)";
        switch (brush) {
            case BRUSH_LAND: return "陆地";
            case BRUSH_SEA: return "海洋";
            case BRUSH_RIVER: return "河流";
            case BRUSH_BORDER: return "国界";
            case BRUSH_MOUNTAIN: return "山脉";
            case BRUSH_CITY: return "城市";
            case BRUSH_PAN: return "平移";
            default: return "未知";
        }
    }

    public long getSeed() { return seed; }
    public float getWorldW() { return worldW; }
    public float getWorldH() { return worldH; }
    public float getSeaRatio() { return seaRatio; }
    public float getFragment() { return fragment; }
    public boolean isShowContours() { return showContours; }
    public boolean isShowBorders() { return showBorders; }
    public void toggleContours() { showContours = !showContours; invalidate(); }
    public void toggleBorders() { showBorders = !showBorders; invalidate(); }
    public void resetView() { camX = worldW / 2; camY = worldH / 2; zoom = 1; invalidate(); }

    public boolean hasContent() {
        return hasLand() || !cities.isEmpty() || !labels.isEmpty()
                || !rivers.isEmpty() || !borders.isEmpty() || !mountains.isEmpty();
    }

    public boolean hasLand() {
        for (int x = 0; x < GW; x++)
            for (int y = 0; y < GH; y++)
                if (height[x][y] > SEA_LEVEL) return true;
        return false;
    }

    public int cityCount() { return cities.size(); }
    public int labelCount() { return labels.size(); }

    public void startPlaceLabel(String text) {
        placingLabel = true;
        pendingLabelText = text;
    }

    public void clear() {
        pushUndo();
        height = new float[GW][GH];
        cities.clear(); labels.clear(); rivers.clear();
        borders.clear(); mountains.clear(); states.clear();
        terrainDirty = true; sceneDirty = true;
        invalidate();
    }

    public void generateRandom() {
        long s = (rnd.nextLong() & 0x7FFFFFFFL);
        if (s == 0) s = 1;
        generateWithSeed(s, worldW, worldH, seaRatio, fragment);
    }

    // ================= 尺寸 / 网格 =================

    private void allocateGrid(float w, float h) {
        worldW = Math.max(64f, w);
        worldH = Math.max(64f, h);
        U = worldW / 1024f;
        if (worldW >= worldH) {
            GW = LONG_GRID;
            GH = Math.max(96, Math.round(LONG_GRID * worldH / worldW));
        } else {
            GH = LONG_GRID;
            GW = Math.max(96, Math.round(LONG_GRID * worldW / worldH));
        }
    }

    /**
     * 种子生成。
     * @param s       种子（同参数同种子 = 同地图）
     * @param wKm     地图宽（km）
     * @param hKm     地图高（km）
     * @param sea     海洋占比 0.15~0.92（地球约 0.71）
     */
    public void generateWithSeed(long s, float wKm, float hKm, float sea) {
        generateWithSeed(s, wKm, hKm, sea, 0.5f);
    }

    /**
     * 种子生成（含离散度）。
     * @param frag 离散度 0~1：0 = 少数整块大陆，1 = 碎成群岛
     */
    public void generateWithSeed(long s, float wKm, float hKm, float sea, float frag) {
        pushUndo();
        allocateGrid(wKm, hKm);
        seed = s;
        seaRatio = clampF(sea, 0.15f, 0.92f);
        fragment = clampF(frag, 0f, 1f);
        Random r = new Random(s * 0x5DEECE66DL + 0xB5L);
        height = new float[GW][GH];
        cities.clear(); labels.clear(); rivers.clear();
        borders.clear(); mountains.clear(); states.clear();
        placingLabel = false;

        long nseed = s * 31L + 7919L;
        buildDiscreteTerrain(r, nseed);

        generateNationsAndFeatures(r);

        camX = worldW / 2; camY = worldH / 2; zoom = 1;
        terrainDirty = true; sceneDirty = true;
        invalidate();
    }

    /**
     * 离散地形：两个尺度的噪声相加——
     *   raw = 高频 fBm（海岸线/山脊/群岛细节）+ w × 低频 fBm（大陆骨架）
     * 离散度 frag 控制低频权重 w 与高频频率：
     *   frag=0   w≈1.6，低频主导 → 少数整块大陆
     *   frag=1   w≈0.1，高频主导且频率很高 → 满图碎成群岛
     * 噪声按地图宽高比做各向同性校正（v 轴乘 worldH/worldW），
     * 陆块不会被拉成横条；最后按目标海陆比取分位数阈值，海陆比精确。
     */
    private void buildDiscreteTerrain(Random r, long nseed) {
        float F0 = 1.8f + fragment * 1.4f;      // 低频：大陆骨架
        float F1 = 4.0f + fragment * 10.0f;     // 高频：海岸线 / 群岛
        float w = 1.5f * (float) Math.pow(1f - fragment, 1.6f) + 0.10f;
        float ay = worldH / worldW;
        float[][] raw = new float[GW][GH];
        for (int gx = 0; gx < GW; gx++) {
            float u = gx / (float) (GW - 1);
            for (int gy = 0; gy < GH; gy++) {
                float v = gy / (float) (GH - 1);
                float low = fbm(u * F0, v * ay * F0, nseed + 101, 4, 2f, .5f);
                float hi = fbm(u * F1, v * ay * F1, nseed + 211, 5, 2.05f, .5f);
                float val = (hi - 0.5f) * 2f + w * (low - 0.5f) * 2f;
                float ed = Math.min(Math.min(u, 1 - u), Math.min(v, 1 - v));
                raw[gx][gy] = val * smoothStep(0.015f, 0.09f, ed);
            }
        }
        float thr = quantile(raw, seaRatio);
        float p995 = quantile(raw, 0.995f);
        float span = Math.max(1e-6f, p995 - thr);
        for (int gx = 0; gx < GW; gx++)
            for (int gy = 0; gy < GH; gy++)
                height[gx][gy] = clampF(SEA_LEVEL + (raw[gx][gy] - thr) / span * (1f - SEA_LEVEL), 0f, 1f);
    }

    /** 取二维场的分位数（q 为 0~1）。 */
    private float quantile(float[][] field, float q) {
        float[] tmp = new float[GW * GH];
        int k = 0;
        for (int gx = 0; gx < GW; gx++)
            for (int gy = 0; gy < GH; gy++) tmp[k++] = field[gx][gy];
        Arrays.sort(tmp);
        int idx = Math.max(0, Math.min(tmp.length - 1, Math.round(q * (tmp.length - 1))));
        return tmp[idx];
    }

    /** 标记陆地连通块（4 邻域），按面积降序记录 id、面积、质心。 */
    private void computeLandComponents() {
        landComp = new int[GW * GH];
        Arrays.fill(landComp, 0);
        List<int[]> infos = new ArrayList<int[]>();
        int[] queue = new int[GW * GH];
        int nextId = 0;
        for (int gx = 0; gx < GW; gx++) {
            for (int gy = 0; gy < GH; gy++) {
                int start = gy * GW + gx;
                if (landComp[start] != 0 || height[gx][gy] <= SEA_LEVEL) continue;
                nextId++;
                int id = nextId;
                int head = 0, tail = 0;
                queue[tail++] = start;
                landComp[start] = id;
                long sumX = 0, sumY = 0;
                int area = 0;
                while (head < tail) {
                    int cur = queue[head++];
                    int cx = cur % GW, cy = cur / GW;
                    sumX += cx; sumY += cy; area++;
                    if (cx > 0) { int n = cur - 1; if (landComp[n] == 0 && height[cx - 1][cy] > SEA_LEVEL) { landComp[n] = id; queue[tail++] = n; } }
                    if (cx < GW - 1) { int n = cur + 1; if (landComp[n] == 0 && height[cx + 1][cy] > SEA_LEVEL) { landComp[n] = id; queue[tail++] = n; } }
                    if (cy > 0) { int n = cur - GW; if (landComp[n] == 0 && height[cx][cy - 1] > SEA_LEVEL) { landComp[n] = id; queue[tail++] = n; } }
                    if (cy < GH - 1) { int n = cur + GW; if (landComp[n] == 0 && height[cx][cy + 1] > SEA_LEVEL) { landComp[n] = id; queue[tail++] = n; } }
                }
                infos.add(new int[]{id, area, (int) (sumX / area), (int) (sumY / area)});
            }
        }
        Collections.sort(infos, new Comparator<int[]>() {
            public int compare(int[] a, int[] b) { return Integer.compare(b[1], a[1]); }
        });
        landCompInfo = new float[infos.size()][4];
        for (int i = 0; i < infos.size(); i++) {
            landCompInfo[i][0] = infos.get(i)[0];
            landCompInfo[i][1] = infos.get(i)[1];
            landCompInfo[i][2] = infos.get(i)[2];
            landCompInfo[i][3] = infos.get(i)[3];
        }
    }

    /** 与已有国家种子保持最小间距。 */
    private boolean farFromStates(float x, float y, float minSep) {
        for (float[] st : states) {
            float dx = st[0] - x, dy = st[1] - y;
            if (dx * dx + dy * dy < minSep * minSep) return false;
        }
        return true;
    }

    private boolean nearAnyLabel(float x, float y, float minSep) {
        for (Label l : labels) {
            float dx = l.x - x, dy = l.y - y;
            if (dx * dx + dy * dy < minSep * minSep) return true;
        }
        for (City c : cities) {
            float dx = c.x - x, dy = c.y - y;
            if (dx * dx + dy * dy < minSep * minSep) return true;
        }
        return false;
    }

    /** 国家、城市、河流、山脉、标注。国家种子点生成后重算国界。 */
    private void generateNationsAndFeatures(Random r) {
        // 国家：按陆地连通块（大陆/大岛）分配——每块陆地各有自己的国家，互不相连的陆块不共属一国
        computeLandComponents();
        float minSep = 110f * U;
        int comps = landCompInfo.length;
        int gridArea = GW * GH;
        int countryTarget = Math.min(comps, 3 + Math.round(fragment * 5f) + r.nextInt(2));
        if (countryTarget < 2) countryTarget = Math.min(comps, 2);
        for (int i = 0; i < comps && states.size() < countryTarget; i++) {
            int area = (int) landCompInfo[i][1];
            if (area < gridArea * 0.002f) continue;    // 太小的岛不放国家
            int per = (area > gridArea * 0.08f) ? 2 : 1;
            for (int n = 0; n < per; n++) {
                float cx = -1, cy = -1;
                for (int t = 0; t < 80; t++) {
                    int cgx = (int) landCompInfo[i][2] + r.nextInt(9) - 4;
                    int cgy = (int) landCompInfo[i][3] + r.nextInt(9) - 4;
                    if (cgx < 0 || cgx >= GW || cgy < 0 || cgy >= GH) continue;
                    if (landComp[cgy * GW + cgx] != (int) landCompInfo[i][0]) continue;
                    if (height[cgx][cgy] < SEA_LEVEL + 0.05f) continue;
                    cx = cgx / (float) (GW - 1) * worldW;
                    cy = cgy / (float) (GH - 1) * worldH;
                    break;
                }
                if (cx < 0) continue;
                if (!farFromStates(cx, cy, minSep)) continue;
                states.add(new float[]{cx, cy});
            }
        }
        // 兜底：若陆地太少没凑够国家，随机补
        int tries = 0;
        while (states.size() < 3 && tries++ < 800) {
            float cx = worldW * 0.1f + r.nextFloat() * worldW * 0.8f;
            float cy = worldH * 0.1f + r.nextFloat() * worldH * 0.8f;
            if (sampleHeight(cx, cy) < SEA_LEVEL + 0.05f) continue;
            if (!farFromStates(cx, cy, minSep * 0.6f)) continue;
            states.add(new float[]{cx, cy});
        }

        // 城市
        int cityTarget = 5 + r.nextInt(4);
        float citySpacing = 78f * U;
        tries = 0;
        while (cities.size() < cityTarget && tries++ < 1500) {
            float cx = worldW * 0.06f + r.nextFloat() * worldW * 0.88f;
            float cy = worldH * 0.06f + r.nextFloat() * worldH * 0.88f;
            if (sampleHeight(cx, cy) < SEA_LEVEL + 0.03f) continue;
            boolean far = true;
            for (City c : cities) {
                float dx = c.x - cx, dy = c.y - cy;
                if (dx * dx + dy * dy < citySpacing * citySpacing) { far = false; break; }
            }
            if (far) cities.add(new City(cx, cy, randomCityName(r)));
        }

        // 河流：沿最陡下降入海
        int riverCount = 2 + r.nextInt(3);
        tries = 0; int added = 0;
        float stepKm = 13f * U;
        while (added < riverCount && tries++ < 500) {
            float x = worldW * 0.06f + r.nextFloat() * worldW * 0.88f;
            float y = worldH * 0.06f + r.nextFloat() * worldH * 0.88f;
            if (sampleHeight(x, y) < 0.62f) continue;
            RiverPath rp = new RiverPath();
            float cx = x, cy = y;
            for (int st = 0; st < 140; st++) {
                rp.points.add(new float[]{cx, cy});
                float hCur = sampleHeight(cx, cy);
                if (st > 4 && hCur < SEA_LEVEL) break;
                float bestH = hCur, bx = cx, by = cy;
                float jitter = (r.nextFloat() - 0.5f) * 0.9f;
                for (int a = 0; a < 12; a++) {
                    double ang = a * Math.PI * 2 / 12 + jitter;
                    float nx = cx + (float) Math.cos(ang) * stepKm;
                    float ny = cy + (float) Math.sin(ang) * stepKm;
                    if (nx < 4 * U || nx > worldW - 4 * U || ny < 4 * U || ny > worldH - 4 * U) continue;
                    float h = sampleHeight(nx, ny);
                    if (h < bestH) { bestH = h; bx = nx; by = ny; }
                }
                if (bx == cx && by == cy) break;
                cx = bx; cy = by;
            }
            if (rp.points.size() >= 5) { rivers.add(rp); added++; }
        }

        // 山脉符号沿高地
        int mCount = 4 + r.nextInt(4);
        tries = 0; added = 0;
        while (added < mCount && tries++ < 500) {
            float x = worldW * 0.06f + r.nextFloat() * worldW * 0.88f;
            float y = worldH * 0.06f + r.nextFloat() * worldH * 0.88f;
            if (sampleHeight(x, y) < 0.55f) continue;
            MountainRange mr = new MountainRange();
            float ang = r.nextFloat() * (float) Math.PI * 2;
            int n = 5 + r.nextInt(4);
            for (int j = 0; j < n; j++) {
                if (sampleHeight(x, y) < SEA_LEVEL) break;
                mr.points.add(new float[]{x, y});
                ang += (r.nextFloat() - 0.5f) * 0.9f;
                x += (float) Math.cos(ang) * 24f * U;
                y += (float) Math.sin(ang) * 24f * U;
                if (x < 0 || x > worldW || y < 0 || y > worldH) break;
            }
            if (mr.points.size() >= 2) { mountains.add(mr); added++; }
        }

        // 名称标注（世界单位字号）
        // 国名不重复（打乱后依次取用）
        List<String> cnames = new ArrayList<String>();
        for (String n : COUNTRY_NAMES) cnames.add(n + "国");
        Collections.shuffle(cnames, r);
        int ci = 0;
        for (float[] st : states)
            labels.add(new Label(st[0], st[1] - 10f * U,
                    cnames.get(ci++ % cnames.size()), 19f));
        // 区域名：避开国名与城市名
        for (int i = 0; i < 2; i++) {
            for (int t = 0; t < 80; t++) {
                float rx = worldW * 0.1f + r.nextFloat() * worldW * 0.8f;
                float ry = worldH * 0.1f + r.nextFloat() * worldH * 0.8f;
                if (sampleHeight(rx, ry) <= 0.45f) continue;
                if (nearAnyLabel(rx, ry, 55f * U)) continue;
                labels.add(new Label(rx, ry, REGION_NAMES[r.nextInt(REGION_NAMES.length)], 15f));
                break;
            }
        }
    }

    // ---------- 噪声 ----------

    private static float smoothStep(float a, float b, float x) {
        if (x <= a) return 0f;
        if (x >= b) return 1f;
        float t = (x - a) / (b - a);
        return t * t * (3 - 2 * t);
    }

    private float hash2(int x, int y, long s) {
        long h = s + 0x9E3779B97F4A7C15L;
        h = (h ^ (long) x) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (long) y) * 0x94D049BB133111EBL;
        h ^= (h >>> 31);
        h *= 0xD6E8FEB86659FD93L;
        h ^= (h >>> 32);
        return (h & 0xFFFFFFL) / (float) 0x1000000L;
    }

    private float noise2D(float x, float y, long s) {
        int xi = (int) Math.floor(x), yi = (int) Math.floor(y);
        float xf = x - xi, yf = y - yi;
        float u = xf * xf * (3 - 2 * xf), v = yf * yf * (3 - 2 * yf);
        float a = hash2(xi, yi, s), b = hash2(xi + 1, yi, s);
        float c = hash2(xi, yi + 1, s), d = hash2(xi + 1, yi + 1, s);
        float top = a + (b - a) * u, bot = c + (d - c) * u;
        return top + (bot - top) * v;
    }

    private float fbm(float x, float y, long s, int oct, float lac, float gain) {
        float sum = 0, amp = 1, freq = 1, norm = 0;
        for (int i = 0; i < oct; i++) {
            sum += amp * noise2D(x * freq, y * freq, s + i * 7919L);
            norm += amp; amp *= gain; freq *= lac;
        }
        return sum / norm;
    }

    // ================= 国界计算 =================

    /**
     * 1) 多源 Dijkstra：国家种子传播领土，穿越代价 = 1 + 5.5*smoothstep(0.58,0.95,h)
     *    —— 高成本区是山脊，边界自然沿山脉和低地分界走。
     * 2) 相邻异主单元 -> 初始边界线段。
     * 3) 线段端点落在河流附近(≈46km) -> 端点吸附到最近河道点，整段沿河画（蓝灰色实线）。
     */
    private void rebuildBorders() {
        terrainBorderPath = new Path();
        riverBorderPath = new Path();
        if (states.size() < 2) return;

        int n = GW * GH;
        double[] dist = new double[n];
        int[] owner = new int[n];
        Arrays.fill(dist, Double.MAX_VALUE);
        Arrays.fill(owner, -1);

        // 索引式二叉堆（每个节点仅一次，支持 decrease-key）
        IntHeap heap = new IntHeap(n);
        for (int i = 0; i < states.size(); i++) {
            int gx = cellX(states.get(i)[0]);
            int gy = cellY(states.get(i)[1]);
            if (gx < 0 || gx >= GW || gy < 0 || gy >= GH) continue;
            if (height[gx][gy] < SEA_LEVEL) continue;
            int id = gy * GW + gx;
            dist[id] = 0; owner[id] = i;
            heap.push(id, 0);
        }

        int[] dx8 = {1, -1, 0, 0, 1, 1, -1, -1};
        int[] dy8 = {0, 0, 1, -1, 1, -1, 1, -1};
        while (!heap.isEmpty()) {
            int u = heap.pop();
            double du = dist[u];
            int ux = u % GW, uy = u / GW;
            for (int a = 0; a < 8; a++) {
                int vx = ux + dx8[a], vy = uy + dy8[a];
                if (vx < 0 || vx >= GW || vy < 0 || vy >= GH) continue;
                float h = height[vx][vy];
                if (h < SEA_LEVEL) continue;
                double c = 1 + 5.5 * smoothStep(0.58f, 0.95f, h) + 0.6 * h;
                if (a >= 4) c *= 1.414;
                int vid = vy * GW + vx;
                double nd = du + c;
                if (nd < dist[vid] - 1e-9) {
                    dist[vid] = nd;
                    owner[vid] = owner[u];
                    if (heap.contains(vid)) heap.decrease(vid, nd);
                    else heap.push(vid, nd);
                }
            }
        }

        // 边界线段 + 河流吸附
        float cw = worldW / (GW - 1), ch = worldH / (GH - 1);
        float snapDist2 = (46f * U) * (46f * U);
        // 河流点索引（简单：全表扫描，河流总点数通常 < 1500）
        int totalRiverPts = 0;
        for (RiverPath rp : rivers) totalRiverPts += rp.points.size();
        float[] rx = new float[totalRiverPts], ry = new float[totalRiverPts];
        int rk = 0;
        for (RiverPath rp : rivers)
            for (float[] p : rp.points) { rx[rk] = p[0]; ry[rk] = p[1]; rk++; }

        for (int gy = 0; gy < GH; gy++) {
            for (int gx = 0; gx < GW; gx++) {
                int o = owner[gy * GW + gx];
                if (o < 0) continue;
                float x0 = gx * cw, y0 = gy * ch;
                if (gx + 1 < GW) {
                    int o2 = owner[gy * GW + gx + 1];
                    if (o2 >= 0 && o2 != o)
                        emitBorderSeg(terrainBorderPath, riverBorderPath, snapDist2, rx, ry,
                                x0 + cw * 0.5f, y0, x0 + cw * 0.5f, y0 + ch);
                }
                if (gy + 1 < GH) {
                    int o2 = owner[(gy + 1) * GW + gx];
                    if (o2 >= 0 && o2 != o)
                        emitBorderSeg(terrainBorderPath, riverBorderPath, snapDist2, rx, ry,
                                x0, y0 + ch * 0.5f, x0 + cw, y0 + ch * 0.5f);
                }
            }
        }
    }

    private void emitBorderSeg(Path normal, Path snapped, float d2,
                               float[] rx, float[] ry,
                               float x1, float y1, float x2, float y2) {
        int i1 = nearestRiver(rx, ry, d2, x1, y1);
        int i2 = nearestRiver(rx, ry, d2, x2, y2);
        if (i1 >= 0 && i2 >= 0 && i1 != i2) {
            snapped.moveTo(rx[i1], ry[i1]);
            snapped.lineTo(rx[i2], ry[i2]);
        } else if (i1 >= 0) {
            snapped.moveTo(rx[i1], ry[i1]);
            snapped.lineTo(x2, y2);
        } else if (i2 >= 0) {
            snapped.moveTo(x1, y1);
            snapped.lineTo(rx[i2], ry[i2]);
        } else {
            normal.moveTo(x1, y1);
            normal.lineTo(x2, y2);
        }
    }

    /** 返回距 (x,y) 且在 d2 内最近的河点索引，找不到返回 -1。 */
    private int nearestRiver(float[] rx, float[] ry, float d2, float x, float y) {
        int best = -1; float bd = d2;
        for (int i = 0; i < rx.length; i++) {
            float dx = rx[i] - x, dy = ry[i] - y;
            float d = dx * dx + dy * dy;
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    /** 索引式优先队列：id 唯一，支持 decrease-key。 */
    private static class IntHeap {
        private int[] heap;   // 1-based，存节点 id
        private int[] pos;    // 节点在堆里的位置，-1 = 不在
        private double[] key; // 节点距离键
        private int size;
        IntHeap(int n) {
            heap = new int[n]; pos = new int[n]; key = new double[n];
            Arrays.fill(pos, -1);
        }
        boolean isEmpty() { return size == 0; }
        boolean contains(int v) { return pos[v] >= 1; }
        void push(int v, double k) {
            key[v] = k; heap[++size] = v; pos[v] = size; siftUp(size);
        }
        void decrease(int v, double k) { key[v] = k; siftUp(pos[v]); }
        int pop() {
            int top = heap[1];
            pos[top] = -1;
            int last = heap[size--];
            if (size >= 1) { heap[1] = last; pos[last] = 1; siftDown(1); }
            return top;
        }
        private void siftUp(int i) {
            int v = heap[i]; double kv = key[v];
            while (i > 1) {
                int p = i / 2;
                if (key[heap[p]] <= kv) break;
                heap[i] = heap[p]; pos[heap[i]] = i; i = p;
            }
            heap[i] = v; pos[v] = i;
        }
        private void siftDown(int i) {
            int v = heap[i]; double kv = key[v];
            while (true) {
                int c = i * 2;
                if (c > size) break;
                if (c + 1 <= size && key[heap[c + 1]] < key[heap[c]]) c++;
                if (key[heap[c]] >= kv) break;
                heap[i] = heap[c]; pos[heap[i]] = i; i = c;
            }
            heap[i] = v; pos[v] = i;
        }
    }

    // ================= 等高线 / 海岸线 =================

    private Path buildContourPath(float level) {
        Path p = new Path();
        float sx = worldW / (GW - 1), sy = worldH / (GH - 1);
        for (int gx = 0; gx < GW - 1; gx++) {
            float x0 = gx * sx;
            for (int gy = 0; gy < GH - 1; gy++) {
                float y0 = gy * sy;
                float h00 = height[gx][gy], h10 = height[gx + 1][gy];
                float h11 = height[gx + 1][gy + 1], h01 = height[gx][gy + 1];
                boolean a = h00 > level, b = h10 > level, c = h11 > level, d = h01 > level;
                if (a == b && b == c && c == d) continue;
                float[] px = new float[4], py = new float[4];
                boolean[] has = new boolean[4];
                if (a != b) { float t = (level - h00) / (h10 - h00); px[0] = x0 + t * sx; py[0] = y0; has[0] = true; }
                if (b != c) { float t = (level - h10) / (h11 - h10); px[1] = x0 + sx; py[1] = y0 + t * sy; has[1] = true; }
                if (d != c) { float t = (level - h01) / (h11 - h01); px[2] = x0 + t * sx; py[2] = y0 + sy; has[2] = true; }
                if (a != d) { float t = (level - h00) / (h01 - h00); px[3] = x0; py[3] = y0 + t * sy; has[3] = true; }
                int e1 = -1, e2 = -1, cnt = 0;
                for (int e = 0; e < 4; e++) if (has[e]) { cnt++; if (e1 < 0) e1 = e; else e2 = e; }
                if (cnt == 2) {
                    p.moveTo(px[e1], py[e1]); p.lineTo(px[e2], py[e2]);
                } else if (cnt == 4) {
                    float center = (h00 + h10 + h11 + h01) / 4f;
                    if (center > level) {
                        p.moveTo(px[0], py[0]); p.lineTo(px[3], py[3]);
                        p.moveTo(px[1], py[1]); p.lineTo(px[2], py[2]);
                    } else {
                        p.moveTo(px[0], py[0]); p.lineTo(px[1], py[1]);
                        p.moveTo(px[2], py[2]); p.lineTo(px[3], py[3]);
                    }
                }
            }
        }
        return p;
    }

    private void rebuildScene() {
        coastlinePath = buildContourPath(SEA_LEVEL);
        contours.clear();
        float level = SEA_LEVEL + CONTOUR_STEP;
        int idx = 1;
        while (level < 0.995f) {
            contours.add(new Contour(buildContourPath(level), (idx % 5 == 0)));
            level += CONTOUR_STEP; idx++;
        }
        rebuildBorders();
        sceneDirty = false;
    }

    // ================= 采样 =================

    private int cellX(float wx) { return Math.round(wx / worldW * (GW - 1)); }
    private int cellY(float wy) { return Math.round(wy / worldH * (GH - 1)); }

    private float sampleHeight(float wx, float wy) {
        if (wx < 0 || wx > worldW || wy < 0 || wy > worldH) return 0f;
        return height[clampInt(cellX(wx), 0, GW - 1)][clampInt(cellY(wy), 0, GH - 1)];
    }

    private static int clampInt(int v, int a, int b) { return v < a ? a : (v > b ? b : v); }
    private static float clampF(float v, float a, float b) { return v < a ? a : (v > b ? b : v); }

    private String randomCityName(Random r) {
        return CITY_PRE[r.nextInt(CITY_PRE.length)] + CITY_SUF[r.nextInt(CITY_SUF.length)];
    }

    // ================= 渲染（世界空间统一路径） =================

    private void ensureTerrainBitmap() {
        if (!terrainDirty && terrainCache != null) return;
        int[] px = new int[GW * GH];
        for (int gx = 0; gx < GW; gx++)
            for (int gy = 0; gy < GH; gy++)
                px[gy * GW + gx] = terrainColor(gx, gy);
        if (terrainCache == null || terrainCache.isRecycled()
                || terrainCache.getWidth() != GW || terrainCache.getHeight() != GH) {
            terrainCache = Bitmap.createBitmap(GW, GH, Bitmap.Config.ARGB_8888);
        }
        terrainCache.setPixels(px, 0, GW, 0, 0, GW, GH);
        terrainDirty = false;
    }

    private int terrainColor(int gx, int gy) {
        float h = height[gx][gy];
        float r, g, b;
        if (h < SEA_LEVEL) {
            float t = h / SEA_LEVEL;
            r = 74 + t * 96; g = 128 + t * 78; b = 172 + t * 56;
        } else {
            float l = (h - SEA_LEVEL) / (1 - SEA_LEVEL);
            if (l < 0.22f) { float t = l / 0.22f; r = 128 + t * 62; g = 176 + t * 34; b = 118 + t * 28; }
            else if (l < 0.45f) { float t = (l - 0.22f) / 0.23f; r = 190 + t * 28; g = 210 - t * 10; b = 146 - t * 14; }
            else if (l < 0.68f) { float t = (l - 0.45f) / 0.23f; r = 218 - t * 24; g = 200 - t * 36; b = 132 - t * 16; }
            else if (l < 0.86f) { float t = (l - 0.68f) / 0.18f; r = 194 - t * 6; g = 164 - t * 18; b = 116 - t * 6; }
            else { float t = (l - 0.86f) / 0.14f; r = 188 + t * 40; g = 146 + t * 78; b = 110 + t * 110; }
            int xm = gx > 0 ? gx - 1 : 0, xp = gx < GW - 1 ? gx + 1 : GW - 1;
            int ym = gy > 0 ? gy - 1 : 0, yp = gy < GH - 1 ? gy + 1 : GH - 1;
            float sh = (height[xm][ym] - height[xp][yp]) * 2.6f;
            float shade = clampF(1f + sh, 0.75f, 1.25f);
            r *= shade; g *= shade; b *= shade;
        }
        return Color.rgb(clamp8(r), clamp8(g), clamp8(b));
    }

    private int clamp8(float v) { int i = Math.round(v); return i < 0 ? 0 : (i > 255 ? 255 : i); }

    private float viewScale() {
        float side = Math.min(getWidth(), getHeight());
        return side / Math.max(worldW, worldH) * zoom;
    }

    private float[] viewToWorld(float vx, float vy) {
        float s = viewScale();
        return new float[]{camX + (vx - getWidth() / 2f) / s, camY + (vy - getHeight() / 2f) / s};
    }

    /**
     * 世界空间渲染。pxPerKm：当前画布每 km 像素数；
     * 文字、线宽都以世界单位（km）定义，随缩放自然放大缩小。
     */
    private void renderWorld(Canvas canvas, float pxPerKm) {
        ensureTerrainBitmap();
        if (sceneDirty) rebuildScene();

        float s = pxPerKm;
        canvas.drawColor(Color.rgb(120, 168, 200));
        canvas.save();
        canvas.scale(s, s);

        Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG);
        canvas.drawBitmap(terrainCache, null, new RectF(0, 0, worldW, worldH), bp);

        borderPaint.setStrokeWidth(3.2f * U);
        borderPaint.setPathEffect(new DashPathEffect(new float[]{12f * U, 8f * U}, 0));
        riverBorderPaint.setStrokeWidth(5f * U);
        riverPaint.setStrokeWidth(4f * U);
        mountainPaint.setStrokeWidth(2.4f * U);
        coastPaint.setStrokeWidth(3.4f * U);
        coastGlowPaint.setStrokeWidth(9f * U);
        contourMinorPaint.setStrokeWidth(1.1f * U);
        contourMajorPaint.setStrokeWidth(2.4f * U);

        if (showBorders) {
            for (BorderPath b : borders) drawPolyline(canvas, b.points, borderPaint, false);
            canvas.drawPath(terrainBorderPath, borderPaint);
        }
        for (MountainRange m : mountains) drawMountains(canvas, m.points);
        for (RiverPath rp : rivers) drawPolyline(canvas, rp.points, riverPaint, true);
        if (showBorders) canvas.drawPath(riverBorderPath, riverBorderPaint);
        if (showBorders && coastlinePath != null && !coastlinePath.isEmpty()) {
            canvas.drawPath(coastlinePath, coastGlowPaint);
            canvas.drawPath(coastlinePath, coastPaint);
        }
        if (showContours) {
            for (Contour ct : contours)
                canvas.drawPath(ct.path, ct.major ? contourMajorPaint : contourMinorPaint);
        }
        for (City c : cities) {
            canvas.drawCircle(c.x, c.y, 6f * U, cityDotPaint);
            canvas.drawCircle(c.x, c.y, 2.6f * U, cityRingPaint);
        }
        for (float[] st : states) drawStar(canvas, st[0], st[1], 7.5f * U);

        // 文字（世界单位字号；size 记的是参考像素，按 U 放大成 km 字号）
        for (City c : cities) drawWorldText(canvas, c.name, c.x + 9f * U, c.y + 4f * U, 13f);
        for (Label l : labels) drawWorldText(canvas, l.text, l.x, l.y, l.size);

        canvas.restore();
    }

    private void drawWorldText(Canvas canvas, String text, float wx, float wy, float refSize) {
        float fs = refSize * U;
        labelPaint.setTextSize(fs);
        float tw = labelPaint.measureText(text);
        canvas.drawRoundRect(new RectF(wx - 3f * U, wy - fs, wx + tw + 5f * U, wy + fs * 0.35f),
                4f * U, 4f * U, labelBgPaint);
        canvas.drawText(text, wx, wy, labelPaint);
    }

    private void drawStar(Canvas canvas, float x, float y, float r) {
        Path p = new Path();
        for (int i = 0; i < 10; i++) {
            double ang = -Math.PI / 2 + i * Math.PI / 5;
            float rr = (i % 2 == 0) ? r : r * 0.45f;
            float px = x + (float) Math.cos(ang) * rr;
            float py = y + (float) Math.sin(ang) * rr;
            if (i == 0) p.moveTo(px, py); else p.lineTo(px, py);
        }
        p.close();
        canvas.drawPath(p, starPaint);
    }

    private void drawPolyline(Canvas canvas, List<float[]> pts, Paint paint, boolean smooth) {
        if (pts.isEmpty()) return;
        Path p = new Path();
        p.moveTo(pts.get(0)[0], pts.get(0)[1]);
        if (smooth && pts.size() > 2) {
            for (int i = 1; i < pts.size() - 1; i++) {
                float mx = (pts.get(i)[0] + pts.get(i + 1)[0]) / 2;
                float my = (pts.get(i)[1] + pts.get(i + 1)[1]) / 2;
                p.quadTo(pts.get(i)[0], pts.get(i)[1], mx, my);
            }
            p.lineTo(pts.get(pts.size() - 1)[0], pts.get(pts.size() - 1)[1]);
        } else {
            for (int i = 1; i < pts.size(); i++) p.lineTo(pts.get(i)[0], pts.get(i)[1]);
        }
        canvas.drawPath(p, paint);
    }

    private void drawMountains(Canvas canvas, List<float[]> pts) {
        float w = 13f * U, h = 17f * U;
        for (float[] pt : pts) {
            float x = pt[0], y = pt[1];
            Path p = new Path();
            p.moveTo(x - w, y + h / 2);
            p.lineTo(x, y - h / 2);
            p.lineTo(x + w, y + h / 2);
            canvas.drawPath(p, mountainPaint);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float s = viewScale();
        canvas.save();
        canvas.translate(getWidth() / 2f - camX * s, getHeight() / 2f - camY * s);
        renderWorld(canvas, s);
        canvas.restore();
    }

    // ================= 导出 =================

    public Bitmap renderToBitmap() {
        int EW, EH;
        if (worldW >= worldH) {
            EW = MAX_EXPORT;
            EH = Math.max(256, Math.round((float) MAX_EXPORT * worldH / worldW));
        } else {
            EH = MAX_EXPORT;
            EW = Math.max(256, Math.round((float) MAX_EXPORT * worldW / worldH));
        }
        Bitmap bmp = Bitmap.createBitmap(EW, EH, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.rgb(244, 241, 232));
        float sc = Math.min((float) EW / worldW, (float) EH / worldH);
        c.save();
        c.translate((EW - worldW * sc) / 2f, (EH - worldH * sc) / 2f);
        renderWorld(c, sc);
        c.restore();
        return bmp;
    }

    // ================= 触控 =================

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();

        if (action == MotionEvent.ACTION_POINTER_DOWN && event.getPointerCount() >= 2) {
            pinching = true; dragging = false;
            currentRiverIndex = currentBorderIndex = currentMountainIndex = -1;
            pinchStartDist = spacing(event);
            pinchStartZoom = zoom;
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_UP) {
            if (event.getPointerCount() <= 2) pinching = false;
            return true;
        }
        if (pinching && action == MotionEvent.ACTION_MOVE && event.getPointerCount() >= 2) {
            float d = spacing(event);
            if (pinchStartDist > 1f) {
                float cx = (event.getX(0) + event.getX(1)) / 2f;
                float cy = (event.getY(0) + event.getY(1)) / 2f;
                float[] before = viewToWorld(cx, cy);
                zoom = clampF(pinchStartZoom * d / pinchStartDist, 1f, MAX_ZOOM);
                float[] after = viewToWorld(cx, cy);
                camX += before[0] - after[0];
                camY += before[1] - after[1];
                clampCam();
            }
            invalidate();
            return true;
        }

        float[] w = viewToWorld(event.getX(), event.getY());

        switch (action) {
            case MotionEvent.ACTION_DOWN:
                if (brush == BRUSH_PAN) {
                    dragging = false;
                    lastX = event.getX(); lastY = event.getY();
                    return true;
                }
                dragging = true;
                lastX = w[0]; lastY = w[1];
                pushUndo();
                if (placingLabel) {
                    labels.add(new Label(w[0], w[1],
                            pendingLabelText == null ? "标注" : pendingLabelText, 16f));
                    placingLabel = false; dragging = false;
                    invalidate(); return true;
                }
                if (brush == BRUSH_LAND || brush == BRUSH_SEA) {
                    paintTerrainAt(w[0], w[1], brush == BRUSH_LAND, 0.55f);
                } else if (brush == BRUSH_RIVER) {
                    currentRiverIndex = rivers.size();
                    rivers.add(new RiverPath());
                    rivers.get(currentRiverIndex).points.add(new float[]{w[0], w[1]});
                } else if (brush == BRUSH_BORDER) {
                    currentBorderIndex = borders.size();
                    borders.add(new BorderPath());
                    borders.get(currentBorderIndex).points.add(new float[]{w[0], w[1]});
                } else if (brush == BRUSH_MOUNTAIN) {
                    currentMountainIndex = mountains.size();
                    mountains.add(new MountainRange());
                    mountains.get(currentMountainIndex).points.add(new float[]{w[0], w[1]});
                } else if (brush == BRUSH_CITY) {
                    cities.add(new City(w[0], w[1], randomCityName(rnd)));
                    dragging = false;
                }
                invalidate();
                return true;

            case MotionEvent.ACTION_MOVE:
                if (brush == BRUSH_PAN) {
                    float sc = viewScale();
                    camX -= (event.getX() - lastX) / sc;
                    camY -= (event.getY() - lastY) / sc;
                    lastX = event.getX(); lastY = event.getY();
                    clampCam();
                    invalidate();
                    return true;
                }
                if (!dragging) return true;
                if (brush == BRUSH_LAND || brush == BRUSH_SEA) {
                    int steps = Math.max(1, (int) (dist(lastX, lastY, w[0], w[1]) / (12f * U)));
                    for (int i = 1; i <= steps; i++) {
                        float t = i / (float) steps;
                        paintTerrainAt(lastX + (w[0] - lastX) * t, lastY + (w[1] - lastY) * t,
                                brush == BRUSH_LAND, 0.5f);
                    }
                } else if (brush == BRUSH_RIVER && currentRiverIndex >= 0
                        && currentRiverIndex < rivers.size()) {
                    rivers.get(currentRiverIndex).points.add(new float[]{w[0], w[1]});
                } else if (brush == BRUSH_BORDER && currentBorderIndex >= 0
                        && currentBorderIndex < borders.size()) {
                    borders.get(currentBorderIndex).points.add(new float[]{w[0], w[1]});
                } else if (brush == BRUSH_MOUNTAIN && currentMountainIndex >= 0
                        && currentMountainIndex < mountains.size()) {
                    mountains.get(currentMountainIndex).points.add(new float[]{w[0], w[1]});
                }
                lastX = w[0]; lastY = w[1];
                invalidate();
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false; pinching = false;
                currentRiverIndex = currentBorderIndex = currentMountainIndex = -1;
                invalidate();
                return true;
        }
        return super.onTouchEvent(event);
    }

    private void clampCam() {
        float margin = Math.max(80f, Math.min(worldW, worldH) * 0.2f);
        camX = clampF(camX, -margin, worldW + margin);
        camY = clampF(camY, -margin, worldH + margin);
    }

    private float spacing(MotionEvent e) {
        float dx = e.getX(0) - e.getX(1), dy = e.getY(0) - e.getY(1);
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private float dist(float x1, float y1, float x2, float y2) {
        float dx = x2 - x1, dy = y2 - y1;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private void paintTerrainAt(float wx, float wy, boolean land, float strength) {
        terrainDirty = true; sceneDirty = true;
        int gx = (int) (wx / worldW * GW);
        int gy = (int) (wy / worldH * GH);
        int radius = 4;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                int x = gx + dx, y = gy + dy;
                if (x < 0 || x >= GW || y < 0 || y >= GH) continue;
                float d = (float) Math.sqrt(dx * dx + dy * dy) / radius;
                if (d > 1) continue;
                float fall = 1 - d;
                if (land) height[x][y] = Math.min(1f, height[x][y] + strength * fall);
                else height[x][y] = Math.max(0f, height[x][y] - strength * fall);
            }
        }
    }

    // ================= 示例 =================

    public void loadSample() {
        pushUndo();
        allocateGrid(1024f, 1024f);
        height = new float[GW][GH];
        cities.clear(); labels.clear(); rivers.clear();
        borders.clear(); mountains.clear(); states.clear();
        placingLabel = false;
        seed = 42; seaRatio = 0.58f; fragment = 0.5f;

        for (int gx = 0; gx < GW; gx++)
            for (int gy = 0; gy < GH; gy++) {
                float wx = gx / (float) (GW - 1) * worldW;
                float wy = gy / (float) (GH - 1) * worldH;
                float dx = (wx - 500) / 330f, dy = (wy - 480) / 300f;
                float v = (float) Math.exp(-(dx * dx + dy * dy));
                float ed = Math.min(Math.min(wx, worldW - wx), Math.min(wy, worldH - wy));
                height[gx][gy] = clampF(v * 1.15f * smoothStep(30f, 120f, ed), 0f, 1f);
            }
        RiverPath rp = new RiverPath();
        float[][] pts = {{430, 360}, {455, 410}, {480, 455}, {520, 500},
                {545, 545}, {560, 590}, {590, 630}};
        for (float[] p : pts) rp.points.add(p);
        rivers.add(rp);
        cities.add(new City(470, 400, "晨风镇"));
        cities.add(new City(540, 530, "临河村"));
        cities.add(new City(360, 520, "西林堡"));
        cities.add(new City(620, 470, "东港"));
        MountainRange mr = new MountainRange();
        float[][] mp = {{380, 400}, {410, 405}, {440, 410}, {465, 418}};
        for (float[] p : mp) mr.points.add(p);
        mountains.add(mr);
        states.add(new float[]{430, 400});
        states.add(new float[]{590, 520});
        labels.add(new Label(400, 300, "青岚大陆", 20f));
        labels.add(new Label(340, 640, "南海", 16f));
        camX = worldW / 2; camY = worldH / 2; zoom = 1;
        terrainDirty = true; sceneDirty = true;
        invalidate();
    }

    // ================= 撤销 =================

    public void undo() {
        if (undoStack.isEmpty()) return;
        redoStack.add(toJsonInternal());
        String s = undoStack.remove(undoStack.size() - 1);
        suppressUndo = true; applyJson(s); suppressUndo = false;
        invalidate();
    }

    public void redo() {
        if (redoStack.isEmpty()) return;
        undoStack.add(toJsonInternal());
        String s = redoStack.remove(redoStack.size() - 1);
        suppressUndo = true; applyJson(s); suppressUndo = false;
        invalidate();
    }

    private void pushUndo() {
        if (suppressUndo) return;
        undoStack.add(toJsonInternal());
        if (undoStack.size() > MAX_UNDO) undoStack.remove(0);
        redoStack.clear();
    }

    // ================= JSON =================

    public String toJson() { return toJsonInternal(); }

    private String toJsonInternal() {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"format\":\"mapmaker\",\"version\":3");
        sb.append(",\"seed\":").append(seed);
        sb.append(",\"ww\":").append(worldW).append(",\"wh\":").append(worldH);
        sb.append(",\"sea\":").append(seaRatio);
        sb.append(",\"frag\":").append(fragment);
        sb.append(",\"gw\":").append(GW).append(",\"gh\":").append(GH);
        sb.append(",\"showContours\":").append(showContours);
        sb.append(",\"showBorders\":").append(showBorders);
        sb.append(",\"height\":\"").append(encodeHeight()).append("\"");
        sb.append(",\"states\":[");
        for (int i = 0; i < states.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('[').append(states.get(i)[0]).append(',').append(states.get(i)[1]).append(']');
        }
        sb.append("],\"cities\":[");
        for (int i = 0; i < cities.size(); i++) {
            City c = cities.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"x\":").append(c.x).append(",\"y\":").append(c.y)
                    .append(",\"name\":").append(q(c.name)).append('}');
        }
        sb.append("],\"labels\":[");
        for (int i = 0; i < labels.size(); i++) {
            Label l = labels.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"x\":").append(l.x).append(",\"y\":").append(l.y)
                    .append(",\"size\":").append(l.size)
                    .append(",\"text\":").append(q(l.text)).append('}');
        }
        sb.append("],\"rivers\":[");
        appendPaths(sb, rivers);
        sb.append("],\"borders\":[");
        appendPaths(sb, borders);
        sb.append("],\"mountains\":[");
        appendPaths(sb, mountains);
        sb.append("]}");
        return sb.toString();
    }

    private void appendPaths(StringBuilder sb, List<?> list) {
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            List<float[]> pts;
            Object o = list.get(i);
            if (o instanceof RiverPath) pts = ((RiverPath) o).points;
            else if (o instanceof BorderPath) pts = ((BorderPath) o).points;
            else pts = ((MountainRange) o).points;
            sb.append('[');
            for (int j = 0; j < pts.size(); j++) {
                if (j > 0) sb.append(',');
                sb.append('[').append(pts.get(j)[0]).append(',').append(pts.get(j)[1]).append(']');
            }
            sb.append(']');
        }
    }

    private String q(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '"' || ch == '\\') sb.append('\\').append(ch);
            else if (ch == '\n') sb.append("\\n");
            else if (ch < 32) sb.append(String.format("\\u%04x", (int) ch));
            else sb.append(ch);
        }
        return sb.append('"').toString();
    }

    private String encodeHeight() {
        byte[] b = new byte[GW * GH];
        int k = 0;
        for (int gx = 0; gx < GW; gx++)
            for (int gy = 0; gy < GH; gy++)
                b[k++] = (byte) Math.round(height[gx][gy] * 255f);
        return Base64.encodeToString(b, Base64.NO_WRAP);
    }

    public boolean fromJson(String json) {
        try { return applyJson(json); } catch (Throwable e) { return false; }
    }

    private boolean applyJson(String json) {
        if (json == null) return false;
        try {
            org.json.JSONObject root = new org.json.JSONObject(json);
            if (!"mapmaker".equals(root.optString("format"))) return false;
            pushUndo();
            allocateGrid((float) root.optDouble("ww", 1024.0), (float) root.optDouble("wh", 1024.0));
            seaRatio = (float) root.optDouble("sea", 0.58);
            fragment = (float) root.optDouble("frag", 0.5);
            seed = root.optLong("seed", seed);
            showContours = root.optBoolean("showContours", true);
            showBorders = root.optBoolean("showBorders", true);
            decodeHeight(root.optString("height", ""), root.optInt("gw", GW), root.optInt("gh", GH));
            cities.clear(); labels.clear(); rivers.clear();
            borders.clear(); mountains.clear(); states.clear();
            org.json.JSONArray sa = root.optJSONArray("states");
            if (sa != null)
                for (int i = 0; i < sa.length(); i++) {
                    org.json.JSONArray pair = sa.getJSONArray(i);
                    states.add(new float[]{(float) pair.getDouble(0), (float) pair.getDouble(1)});
                }
            org.json.JSONArray ca = root.optJSONArray("cities");
            if (ca != null)
                for (int i = 0; i < ca.length(); i++) {
                    org.json.JSONObject o = ca.getJSONObject(i);
                    cities.add(new City((float) o.getDouble("x"), (float) o.getDouble("y"),
                            o.optString("name", "城镇")));
                }
            org.json.JSONArray la = root.optJSONArray("labels");
            if (la != null)
                for (int i = 0; i < la.length(); i++) {
                    org.json.JSONObject o = la.getJSONObject(i);
                    labels.add(new Label((float) o.getDouble("x"), (float) o.getDouble("y"),
                            o.optString("text", ""), (float) o.optDouble("size", 16)));
                }
            readPaths(root.optJSONArray("rivers"), 0);
            readPaths(root.optJSONArray("borders"), 1);
            readPaths(root.optJSONArray("mountains"), 2);
            camX = worldW / 2; camY = worldH / 2; zoom = 1;
            terrainDirty = true; sceneDirty = true;
            invalidate();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void decodeHeight(String hx, int sw, int sh) {
        height = new float[GW][GH];
        if (hx == null || hx.isEmpty()) return;
        try {
            byte[] b = Base64.decode(hx, Base64.DEFAULT);
            if (sw == GW && sh == GH) {
                int k = 0;
                for (int gx = 0; gx < GW && k < b.length; gx++)
                    for (int gy = 0; gy < GH && k < b.length; gy++)
                        height[gx][gy] = (b[k++] & 0xFF) / 255f;
            } else {
                for (int gx = 0; gx < GW; gx++) {
                    int sx = Math.min(sw - 1, gx * sw / GW);
                    for (int gy = 0; gy < GH; gy++) {
                        int sy = Math.min(sh - 1, gy * sh / GH);
                        int idx = sy * sw + sx;
                        if (idx < b.length) height[gx][gy] = (b[idx] & 0xFF) / 255f;
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void readPaths(org.json.JSONArray arr, int kind) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            List<float[]> pts = new ArrayList<float[]>();
            try {
                org.json.JSONArray pa = arr.getJSONArray(i);
                for (int j = 0; j < pa.length(); j++) {
                    org.json.JSONArray p = pa.getJSONArray(j);
                    pts.add(new float[]{(float) p.getDouble(0), (float) p.getDouble(1)});
                }
            } catch (Exception ignored) {
            }
            if (kind == 0) { RiverPath rp = new RiverPath(); rp.points = pts; rivers.add(rp); }
            else if (kind == 1) { BorderPath bp = new BorderPath(); bp.points = pts; borders.add(bp); }
            else { MountainRange mr = new MountainRange(); mr.points = pts; mountains.add(mr); }
        }
    }

    private static class City {
        float x, y; String name;
        City(float x, float y, String name) { this.x = x; this.y = y; this.name = name; }
    }
    private static class Label {
        float x, y, size; String text;
        Label(float x, float y, String text, float size) {
            this.x = x; this.y = y; this.text = text; this.size = size;
        }
    }
    private static class RiverPath { List<float[]> points = new ArrayList<float[]>(); }
    private static class BorderPath { List<float[]> points = new ArrayList<float[]>(); }
    private static class MountainRange { List<float[]> points = new ArrayList<float[]>(); }
}
