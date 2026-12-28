package com.ocity.mapmaker.desktop;

import org.json.JSONArray;
import org.json.JSONObject;

import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * 星图地图工坊 —— 地图数据模型（纯 Java，无 UI 依赖）。
 * 与 Android 版 MapView 使用同一套生成算法：
 *   · 地形：高频 fBm + w×低频 fBm（离散度控制 w 与频率），按海陆比分位数阈值
 *   · 国界：地势加权多源 Dijkstra（山脉为屏障）+ 河流吸附
 *   · 等高线 / 海岸线：Marching Squares
 * 世界坐标单位 = 公里。
 */
public class MapModel {

    public static final float SEA_LEVEL = 0.38f;
    public static final float CONTOUR_STEP = 0.06f;
    private static final int LONG_GRID = 512;

    public float worldW = 1024f, worldH = 1024f;
    public float seaRatio = 0.58f;
    public float fragment = 0.5f;
    public long seed = 1;
    public int GW = 512, GH = 512;
    public float U = 1f;

    public float[][] height = new float[GW][GH];
    public List<City> cities = new ArrayList<City>();
    public List<Label> labels = new ArrayList<Label>();
    public List<RiverPath> rivers = new ArrayList<RiverPath>();
    public List<BorderPath> borders = new ArrayList<BorderPath>();
    public List<MountainRange> mountains = new ArrayList<MountainRange>();
    public List<float[]> states = new ArrayList<float[]>();

    public Path2D.Float terrainBorderPath = new Path2D.Float();
    public Path2D.Float riverBorderPath = new Path2D.Float();
    public Path2D.Float coastlinePath = new Path2D.Float();
    public List<Contour> contours = new ArrayList<Contour>();
    public boolean sceneDirty = true;

    private int[] landComp = new int[0];
    private float[][] landCompInfo = new float[0][4];

    private static final String[] COUNTRY_NAMES = {"森邻", "青岚", "云溪", "石桥", "白桦",
            "南湾", "北岭", "星辰", "雾港", "松林", "月泉", "碧野", "望海", "岚川"};
    private static final String[] CITY_PRE = {"森邻", "青岚", "云溪", "石桥", "白桦", "南湾",
            "北岭", "星辰", "雾港", "溪谷", "望海", "松林", "月泉", "碧野"};
    private static final String[] CITY_SUF = {"镇", "城", "港", "村", "堡"};
    private static final String[] REGION_NAMES = {"青岚原", "雾泽", "星陨谷", "碧风湾",
            "石林", "云梦泽", "落霞岭"};

    public static class Contour {
        public Path2D.Float path;
        public boolean major;
        public Contour(Path2D.Float p, boolean m) { path = p; major = m; }
    }
    public static class City {
        public float x, y; public String name;
        public City(float x, float y, String name) { this.x = x; this.y = y; this.name = name; }
    }
    public static class Label {
        public float x, y, size; public String text;
        public Label(float x, float y, String text, float size) {
            this.x = x; this.y = y; this.text = text; this.size = size;
        }
    }
    public static class RiverPath { public List<float[]> points = new ArrayList<float[]>(); }
    public static class BorderPath { public List<float[]> points = new ArrayList<float[]>(); }
    public static class MountainRange { public List<float[]> points = new ArrayList<float[]>(); }

    // ================= 生成 =================

    public void generate(long seed, float wKm, float hKm, float sea, float frag) {
        allocateGrid(wKm, hKm);
        this.seed = seed;
        seaRatio = clampF(sea, 0.15f, 0.92f);
        fragment = clampF(frag, 0f, 1f);
        Random r = new Random(seed * 0x5DEECE66DL + 0xB5L);
        height = new float[GW][GH];
        cities.clear(); labels.clear(); rivers.clear();
        borders.clear(); mountains.clear(); states.clear();

        long nseed = seed * 31L + 7919L;
        buildDiscreteTerrain(r, nseed);
        generateNationsAndFeatures(r);
        sceneDirty = true;
    }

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

    private void buildDiscreteTerrain(Random r, long nseed) {
        float F0 = 1.8f + fragment * 1.4f;
        float F1 = 4.0f + fragment * 10.0f;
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

    private float quantile(float[][] field, float q) {
        float[] tmp = new float[GW * GH];
        int k = 0;
        for (int gx = 0; gx < GW; gx++)
            for (int gy = 0; gy < GH; gy++) tmp[k++] = field[gx][gy];
        Arrays.sort(tmp);
        int idx = Math.max(0, Math.min(tmp.length - 1, Math.round(q * (tmp.length - 1))));
        return tmp[idx];
    }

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

    private void generateNationsAndFeatures(Random r) {
        computeLandComponents();
        float minSep = 110f * U;
        int comps = landCompInfo.length;
        int gridArea = GW * GH;
        int countryTarget = Math.min(comps, 3 + Math.round(fragment * 5f) + r.nextInt(2));
        if (countryTarget < 2) countryTarget = Math.min(comps, 2);
        for (int i = 0; i < comps && states.size() < countryTarget; i++) {
            int area = (int) landCompInfo[i][1];
            if (area < gridArea * 0.002f) continue;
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
        int tries = 0;
        while (states.size() < 3 && tries++ < 800) {
            float cx = worldW * 0.1f + r.nextFloat() * worldW * 0.8f;
            float cy = worldH * 0.1f + r.nextFloat() * worldH * 0.8f;
            if (sampleHeight(cx, cy) < SEA_LEVEL + 0.05f) continue;
            if (!farFromStates(cx, cy, minSep * 0.6f)) continue;
            states.add(new float[]{cx, cy});
        }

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

        List<String> cnames = new ArrayList<String>();
        for (String n : COUNTRY_NAMES) cnames.add(n + "国");
        Collections.shuffle(cnames, r);
        int ci = 0;
        for (float[] st : states)
            labels.add(new Label(st[0], st[1] - 10f * U,
                    cnames.get(ci++ % cnames.size()), 19f));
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

    private String randomCityName(Random r) {
        return CITY_PRE[r.nextInt(CITY_PRE.length)] + CITY_SUF[r.nextInt(CITY_SUF.length)];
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

    private static float clampF(float v, float a, float b) { return v < a ? a : (v > b ? b : v); }
    private static int clampInt(int v, int a, int b) { return v < a ? a : (v > b ? b : v); }

    public float sampleHeight(float wx, float wy) {
        if (wx < 0 || wx > worldW || wy < 0 || wy > worldH) return 0f;
        int gx = clampInt(Math.round(wx / worldW * (GW - 1)), 0, GW - 1);
        int gy = clampInt(Math.round(wy / worldH * (GH - 1)), 0, GH - 1);
        return height[gx][gy];
    }

    // ================= 国界 / 等高线 =================

    public void rebuildScene() {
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

    private Path2D.Float buildContourPath(float level) {
        Path2D.Float p = new Path2D.Float();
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

    private void rebuildBorders() {
        terrainBorderPath = new Path2D.Float();
        riverBorderPath = new Path2D.Float();
        if (states.size() < 2) return;

        int n = GW * GH;
        double[] dist = new double[n];
        int[] owner = new int[n];
        Arrays.fill(dist, Double.MAX_VALUE);
        Arrays.fill(owner, -1);

        IntHeap heap = new IntHeap(n);
        for (int i = 0; i < states.size(); i++) {
            int gx = Math.round(states.get(i)[0] / worldW * (GW - 1));
            int gy = Math.round(states.get(i)[1] / worldH * (GH - 1));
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

        float cw = worldW / (GW - 1), ch = worldH / (GH - 1);
        float snapDist2 = (46f * U) * (46f * U);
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

    private void emitBorderSeg(Path2D.Float normal, Path2D.Float snapped, float d2,
                               float[] rx, float[] ry,
                               float x1, float y1, float x2, float y2) {
        int i1 = nearestRiver(rx, ry, d2, x1, y1);
        int i2 = nearestRiver(rx, ry, d2, x2, y2);
        if (i1 >= 0 && i2 >= 0 && i1 != i2) {
            snapped.moveTo(rx[i1], ry[i1]); snapped.lineTo(rx[i2], ry[i2]);
        } else if (i1 >= 0) {
            snapped.moveTo(rx[i1], ry[i1]); snapped.lineTo(x2, y2);
        } else if (i2 >= 0) {
            snapped.moveTo(x1, y1); snapped.lineTo(rx[i2], ry[i2]);
        } else {
            normal.moveTo(x1, y1); normal.lineTo(x2, y2);
        }
    }

    private int nearestRiver(float[] rx, float[] ry, float d2, float x, float y) {
        int best = -1; float bd = d2;
        for (int i = 0; i < rx.length; i++) {
            float dx = rx[i] - x, dy = ry[i] - y;
            float d = dx * dx + dy * dy;
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }

    private static class IntHeap {
        private int[] heap; private int[] pos; private double[] key; private int size;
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

    // ================= 颜色 =================

    public int terrainColor(int gx, int gy) {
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
        return 0xFF000000 | (clamp8(r) << 16) | (clamp8(g) << 8) | clamp8(b);
    }

    private static int clamp8(float v) { int i = Math.round(v); return i < 0 ? 0 : (i > 255 ? 255 : i); }

    // ================= JSON =================

    public String toJson() {
        JSONObject root = new JSONObject();
        root.put("format", "mapmaker");
        root.put("version", 3);
        root.put("seed", seed);
        root.put("ww", worldW);
        root.put("wh", worldH);
        root.put("sea", seaRatio);
        root.put("frag", fragment);
        root.put("gw", GW);
        root.put("gh", GH);
        root.put("height", encodeHeight());
        JSONArray sa = new JSONArray();
        for (float[] st : states) sa.put(new JSONArray().put(st[0]).put(st[1]));
        root.put("states", sa);
        JSONArray ca = new JSONArray();
        for (City c : cities) {
            JSONObject o = new JSONObject();
            o.put("x", c.x); o.put("y", c.y); o.put("name", c.name);
            ca.put(o);
        }
        root.put("cities", ca);
        JSONArray la = new JSONArray();
        for (Label l : labels) {
            JSONObject o = new JSONObject();
            o.put("x", l.x); o.put("y", l.y); o.put("size", l.size); o.put("text", l.text);
            la.put(o);
        }
        root.put("labels", la);
        root.put("rivers", pathsToJson(rivers));
        root.put("borders", pathsToJson(borders));
        root.put("mountains", pathsToJson(mountains));
        return root.toString();
    }

    private JSONArray pathsToJson(List<?> list) {
        JSONArray arr = new JSONArray();
        for (Object o : list) {
            List<float[]> pts;
            if (o instanceof RiverPath) pts = ((RiverPath) o).points;
            else if (o instanceof BorderPath) pts = ((BorderPath) o).points;
            else pts = ((MountainRange) o).points;
            JSONArray pa = new JSONArray();
            for (float[] p : pts) pa.put(new JSONArray().put(p[0]).put(p[1]));
            arr.put(pa);
        }
        return arr;
    }

    private String encodeHeight() {
        byte[] b = new byte[GW * GH];
        int k = 0;
        for (int gx = 0; gx < GW; gx++)
            for (int gy = 0; gy < GH; gy++)
                b[k++] = (byte) Math.round(height[gx][gy] * 255f);
        return Base64.getEncoder().encodeToString(b);
    }

    public boolean fromJson(String json) {
        try {
            JSONObject root = new JSONObject(json);
            if (!"mapmaker".equals(root.optString("format"))) return false;
            allocateGrid((float) root.optDouble("ww", 1024.0), (float) root.optDouble("wh", 1024.0));
            seaRatio = (float) root.optDouble("sea", 0.58);
            fragment = (float) root.optDouble("frag", 0.5);
            seed = root.optLong("seed", seed);
            decodeHeight(root.optString("height", ""), root.optInt("gw", GW), root.optInt("gh", GH));
            cities.clear(); labels.clear(); rivers.clear();
            borders.clear(); mountains.clear(); states.clear();
            JSONArray sa = root.optJSONArray("states");
            if (sa != null)
                for (int i = 0; i < sa.length(); i++) {
                    JSONArray pair = sa.getJSONArray(i);
                    states.add(new float[]{(float) pair.getDouble(0), (float) pair.getDouble(1)});
                }
            JSONArray ca = root.optJSONArray("cities");
            if (ca != null)
                for (int i = 0; i < ca.length(); i++) {
                    JSONObject o = ca.getJSONObject(i);
                    cities.add(new City((float) o.getDouble("x"), (float) o.getDouble("y"),
                            o.optString("name", "城镇")));
                }
            JSONArray la = root.optJSONArray("labels");
            if (la != null)
                for (int i = 0; i < la.length(); i++) {
                    JSONObject o = la.getJSONObject(i);
                    labels.add(new Label((float) o.getDouble("x"), (float) o.getDouble("y"),
                            o.optString("text", ""), (float) o.optDouble("size", 16)));
                }
            readPaths(root.optJSONArray("rivers"), 0);
            readPaths(root.optJSONArray("borders"), 1);
            readPaths(root.optJSONArray("mountains"), 2);
            sceneDirty = true;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void decodeHeight(String hx, int sw, int sh) {
        height = new float[GW][GH];
        if (hx == null || hx.isEmpty()) return;
        try {
            byte[] b = Base64.getDecoder().decode(hx);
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

    private void readPaths(JSONArray arr, int kind) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            List<float[]> pts = new ArrayList<float[]>();
            try {
                JSONArray pa = arr.getJSONArray(i);
                for (int j = 0; j < pa.length(); j++) {
                    JSONArray p = pa.getJSONArray(j);
                    pts.add(new float[]{(float) p.getDouble(0), (float) p.getDouble(1)});
                }
            } catch (Exception ignored) {
            }
            if (kind == 0) { RiverPath rp = new RiverPath(); rp.points = pts; rivers.add(rp); }
            else if (kind == 1) { BorderPath bp = new BorderPath(); bp.points = pts; borders.add(bp); }
            else { MountainRange mr = new MountainRange(); mr.points = pts; mountains.add(mr); }
        }
    }

    // ================= 示例 =================

    public void loadSample() {
        allocateGrid(1024f, 1024f);
        height = new float[GW][GH];
        cities.clear(); labels.clear(); rivers.clear();
        borders.clear(); mountains.clear(); states.clear();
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
        sceneDirty = true;
    }
}
