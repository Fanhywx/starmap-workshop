package com.ocity.mapmaker.desktop;

import javax.swing.JPanel;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.List;

/**
 * 地图画布（Swing）：渲染 MapModel，支持拖动平移、滚轮缩放。
 */
public class MapCanvas extends JPanel {

    public MapModel model;
    public double camX, camY;      // 视口中心（km）
    public double zoom = 1.0;      // 1 = 整图适配
    public boolean showContours = true;
    public boolean showBorders = true;

    private BufferedImage terrainCache;
    private boolean terrainDirty = true;

    private int lastX, lastY;
    private boolean dragging = false;

    public MapCanvas(MapModel model) {
        this.model = model;
        setBackground(new Color(120, 168, 200));
        camX = model.worldW / 2.0;
        camY = model.worldH / 2.0;
        MouseAdapter ma = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                lastX = e.getX(); lastY = e.getY(); dragging = true;
            }
            @Override public void mouseReleased(MouseEvent e) { dragging = false; }
            @Override public void mouseDragged(MouseEvent e) {
                if (!dragging) return;
                double s = viewScale();
                camX -= (e.getX() - lastX) / s;
                camY -= (e.getY() - lastY) / s;
                lastX = e.getX(); lastY = e.getY();
                clampCam();
                repaint();
            }
            @Override public void mouseWheelMoved(MouseWheelEvent e) {
                double mx = e.getX(), my = e.getY();
                double[] before = viewToWorld(mx, my);
                double factor = Math.pow(1.15, -e.getWheelRotation());
                zoom = Math.max(1.0, Math.min(60.0, zoom * factor));
                double[] after = viewToWorld(mx, my);
                camX += before[0] - after[0];
                camY += before[1] - after[1];
                clampCam();
                repaint();
            }
        };
        addMouseListener(ma);
        addMouseMotionListener(ma);
        addMouseWheelListener(ma);
    }

    public void resetView() {
        camX = model.worldW / 2.0;
        camY = model.worldH / 2.0;
        zoom = 1.0;
        terrainDirty = true;
        repaint();
    }

    public void markDirty() { terrainDirty = true; repaint(); }

    private void clampCam() {
        double margin = Math.max(80.0, Math.min(model.worldW, model.worldH) * 0.2);
        camX = Math.max(-margin, Math.min(model.worldW + margin, camX));
        camY = Math.max(-margin, Math.min(model.worldH + margin, camY));
    }

    private double viewScale() {
        double side = Math.min(getWidth(), getHeight());
        return side / Math.max(model.worldW, model.worldH) * zoom;
    }

    private double[] viewToWorld(double vx, double vy) {
        double s = viewScale();
        return new double[]{camX + (vx - getWidth() / 2.0) / s,
                camY + (vy - getHeight() / 2.0) / s};
    }

    private BufferedImage getTerrainImage() {
        if (!terrainDirty && terrainCache != null) return terrainCache;
        BufferedImage img = new BufferedImage(model.GW, model.GH, BufferedImage.TYPE_INT_ARGB);
        for (int gx = 0; gx < model.GW; gx++)
            for (int gy = 0; gy < model.GH; gy++)
                img.setRGB(gx, gy, model.terrainColor(gx, gy));
        terrainCache = img;
        terrainDirty = false;
        return img;
    }

    @Override
    protected void paintComponent(java.awt.Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        double s = viewScale();
        double tx = getWidth() / 2.0 - camX * s;
        double ty = getHeight() / 2.0 - camY * s;
        renderMap(g2, s, tx, ty);
    }

    /** 把整张地图按给定缩放/偏移画到 Graphics2D 上（屏幕与导出共用）。 */
    public void renderMap(Graphics2D g2, double scale, double tx, double ty) {
        if (model.sceneDirty) model.rebuildScene();
        BufferedImage terr = getTerrainImage();

        g2.setColor(new Color(120, 168, 200));
        g2.fillRect(0, 0, (int) Math.ceil(model.worldW * scale + tx + 10),
                (int) Math.ceil(model.worldH * scale + ty + 10));

        g2.translate(tx, ty);
        g2.scale(scale, scale);

        // 地形底图
        g2.drawImage(terr, 0, 0, Math.round(model.worldW), Math.round(model.worldH), null);

        float U = model.U;
        Color borderColor = new Color(122, 64, 58);
        Color riverBorderColor = new Color(66, 106, 170);
        Color riverColor = new Color(64, 124, 176);
        Color mountainColor = new Color(112, 94, 78);
        Color cityColor = new Color(55, 55, 55);
        Color cityRing = new Color(250, 247, 236);
        Color labelColor = new Color(40, 40, 40);
        Color labelBg = new Color(255, 252, 240, 195);
        Color coastColor = new Color(40, 84, 72);
        Color coastGlow = new Color(255, 255, 240, 80);
        Color contourMinor = new Color(80, 95, 60, 120);
        Color contourMajor = new Color(66, 78, 46, 190);
        Color starColor = new Color(196, 64, 52);

        // 手绘旧国界
        if (showBorders) {
            g2.setStroke(new BasicStroke(3.2f * U, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
                    1f, new float[]{12f * U, 8f * U}, 0f));
            g2.setColor(borderColor);
            for (MapModel.BorderPath b : model.borders) drawPolyline(g2, b.points, false);
            g2.draw(model.terrainBorderPath);
        }

        // 山脉
        g2.setColor(mountainColor);
        g2.setStroke(new BasicStroke(2.4f * U, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (MapModel.MountainRange m : model.mountains) drawMountains(g2, m.points, U);

        // 河流
        g2.setColor(riverColor);
        g2.setStroke(new BasicStroke(4f * U, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (MapModel.RiverPath rp : model.rivers) drawPolyline(g2, rp.points, true);

        // 沿河国界
        if (showBorders) {
            g2.setColor(riverBorderColor);
            g2.setStroke(new BasicStroke(5f * U, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.draw(model.riverBorderPath);
        }

        // 海岸线
        if (showBorders && model.coastlinePath != null) {
            g2.setColor(coastGlow);
            g2.setStroke(new BasicStroke(9f * U, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.draw(model.coastlinePath);
            g2.setColor(coastColor);
            g2.setStroke(new BasicStroke(3.4f * U, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.draw(model.coastlinePath);
        }

        // 等高线
        if (showContours) {
            for (MapModel.Contour ct : model.contours) {
                g2.setColor(ct.major ? contourMajor : contourMinor);
                g2.setStroke(new BasicStroke((ct.major ? 2.4f : 1.1f) * U));
                g2.draw(ct.path);
            }
        }

        // 城市
        for (MapModel.City c : model.cities) {
            g2.setColor(cityColor);
            g2.fill(new Ellipse2D.Double(c.x - 6 * U, c.y - 6 * U, 12 * U, 12 * U));
            g2.setColor(cityRing);
            g2.fill(new Ellipse2D.Double(c.x - 2.6 * U, c.y - 2.6 * U, 5.2 * U, 5.2 * U));
        }

        // 首都星
        g2.setColor(starColor);
        for (float[] st : model.states) drawStar(g2, st[0], st[1], 7.5f * U);

        // 文字（世界单位字号）
        Font base = new Font("SansSerif", Font.BOLD, 12);
        for (MapModel.City c : model.cities)
            drawWorldText(g2, c.name, c.x + 9f * U, c.y + 4f * U, 13f, U, labelColor, labelBg, base);
        for (MapModel.Label l : model.labels)
            drawWorldText(g2, l.text, l.x, l.y, l.size, U, labelColor, labelBg, base);
    }

    private void drawWorldText(Graphics2D g2, String text, double wx, double wy, float refSize,
                               float U, Color fg, Color bg, Font base) {
        float fs = Math.max(8f, refSize * U);
        g2.setFont(base.deriveFont(fs));
        g2.setColor(fg);
        double tw = g2.getFontMetrics().stringWidth(text);
        g2.setColor(bg);
        g2.fill(new Rectangle2D.Double(wx - 3 * U, wy - fs, tw + 8 * U, fs * 1.35));
        g2.setColor(fg);
        g2.drawString(text, (float) wx, (float) wy);
    }

    private void drawPolyline(Graphics2D g2, List<float[]> pts, boolean smooth) {
        if (pts.isEmpty()) return;
        Path2D.Float p = new Path2D.Float();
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
        g2.draw(p);
    }

    private void drawMountains(Graphics2D g2, List<float[]> pts, float U) {
        float w = 13f * U, h = 17f * U;
        for (float[] pt : pts) {
            Path2D.Float p = new Path2D.Float();
            p.moveTo(pt[0] - w, pt[1] + h / 2);
            p.lineTo(pt[0], pt[1] - h / 2);
            p.lineTo(pt[0] + w, pt[1] + h / 2);
            g2.draw(p);
        }
    }

    private void drawStar(Graphics2D g2, float x, float y, float r) {
        Path2D.Float p = new Path2D.Float();
        for (int i = 0; i < 10; i++) {
            double ang = -Math.PI / 2 + i * Math.PI / 5;
            float rr = (i % 2 == 0) ? r : r * 0.45f;
            float px = x + (float) Math.cos(ang) * rr;
            float py = y + (float) Math.sin(ang) * rr;
            if (i == 0) p.moveTo(px, py); else p.lineTo(px, py);
        }
        p.closePath();
        g2.fill(p);
    }

    /** 导出整张地图为位图（长边 4096）。 */
    public BufferedImage exportImage(int maxSide) {
        int ew, eh;
        if (model.worldW >= model.worldH) {
            ew = maxSide;
            eh = Math.max(256, Math.round((float) maxSide * model.worldH / model.worldW));
        } else {
            eh = maxSide;
            ew = Math.max(256, Math.round((float) maxSide * model.worldW / model.worldH));
        }
        BufferedImage img = new BufferedImage(ew, eh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2 = img.createGraphics();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2.setColor(new Color(244, 241, 232));
        g2.fillRect(0, 0, ew, eh);
        double sc = Math.min((double) ew / model.worldW, (double) eh / model.worldH);
        double tx = (ew - model.worldW * sc) / 2.0;
        double ty = (eh - model.worldH * sc) / 2.0;
        renderMap(g2, sc, tx, ty);
        g2.dispose();
        return img;
    }
}
