package com.ocity.mapmaker.desktop;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 星图地图工坊 桌面版（Windows / Linux / macOS 通用）。
 */
public class MainFrame extends JFrame {

    private final MapModel model = new MapModel();
    private final MapCanvas canvas = new MapCanvas(model);
    private final JLabel status = new JLabel(" ");

    private long lastSeed = 1;
    private float lastW = 1024f, lastH = 1024f, lastSea = 0.58f, lastFrag = 0.5f;

    public MainFrame() {
        super("星图地图工坊 桌面版");
        setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        setSize(1200, 800);
        setLocationRelativeTo(null);

        JToolBarPanel bar = new JToolBarPanel();
        JButton gen = new JButton("生成地图…");
        gen.addActionListener(e -> showGenerateDialog());
        bar.add(gen);
        JButton reset = new JButton("复位视图");
        reset.addActionListener(e -> canvas.resetView());
        bar.add(reset);
        final JCheckBox cbContour = new JCheckBox("等高线", true);
        cbContour.addActionListener(e -> { canvas.showContours = cbContour.isSelected(); canvas.repaint(); });
        bar.add(cbContour);
        final JCheckBox cbBorder = new JCheckBox("国界/海岸线", true);
        cbBorder.addActionListener(e -> { canvas.showBorders = cbBorder.isSelected(); canvas.repaint(); });
        bar.add(cbBorder);
        JButton export = new JButton("导出 PNG…");
        export.addActionListener(e -> exportPng());
        bar.add(export);
        JButton save = new JButton("保存工程…");
        save.addActionListener(e -> saveProject());
        bar.add(save);
        JButton open = new JButton("打开工程…");
        open.addActionListener(e -> openProject());
        bar.add(open);
        JButton sample = new JButton("示例");
        sample.addActionListener(e -> { model.loadSample(); canvas.markDirty(); updateStatus(); });
        bar.add(sample);
        bar.add(Box.createHorizontalGlue());
        add(bar, BorderLayout.NORTH);

        add(canvas, BorderLayout.CENTER);

        status.setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
        add(status, BorderLayout.SOUTH);

        // 默认生成一张地图
        lastSeed = (System.currentTimeMillis() & 0x7FFFFFFFL);
        if (lastSeed == 0) lastSeed = 1;
        model.generate(lastSeed, lastW, lastH, lastSea, lastFrag);
        canvas.resetView();
        updateStatus();
    }

    /** 简单的工具条容器。 */
    private static class JToolBarPanel extends JPanel {
        JToolBarPanel() { super(new FlowLayout(FlowLayout.LEFT, 6, 6)); }
    }

    private void updateStatus() {
        status.setText(String.format(
                "种子 %d  |  %.0f×%.0f km  |  海 %d%%  |  离散 %d%%  |  城市 %d  标注 %d  |  网格 %d×%d（1格≈%.1f km）",
                model.seed, model.worldW, model.worldH,
                Math.round(model.seaRatio * 100), Math.round(model.fragment * 100),
                model.cities.size(), model.labels.size(), model.GW, model.GH,
                model.worldW / model.GW));
    }

    // ================= 生成对话框 =================

    private void showGenerateDialog() {
        final JDialog dlg = new JDialog(this, "生成地图", true);
        dlg.setLayout(new BorderLayout(8, 8));

        final JTextField seedField = new JTextField(String.valueOf(lastSeed), 12);
        final JTextField wField = new JTextField(String.valueOf(Math.round(lastW)), 8);
        final JTextField hField = new JTextField(String.valueOf(Math.round(lastH)), 8);

        final JSlider seaSlider = new JSlider(15, 92, Math.round(lastSea * 100));
        final JLabel seaLabel = new JLabel("海洋占比：" + Math.round(lastSea * 100) + "%");
        seaSlider.addChangeListener(e -> seaLabel.setText(
                "海洋占比：" + seaSlider.getValue() + "%" + (Math.abs(seaSlider.getValue() - 71) <= 1 ? "（地球）" : "")));

        final JSlider fragSlider = new JSlider(0, 100, Math.round(lastFrag * 100));
        final JLabel fragLabel = new JLabel("离散度：" + Math.round(lastFrag * 100) + "%");
        fragSlider.addChangeListener(e -> fragLabel.setText("离散度：" + fragSlider.getValue() + "%"));

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 6, 4, 6);
        c.anchor = GridBagConstraints.WEST;
        c.gridx = 0; c.gridy = 0; form.add(new JLabel("种子"), c);
        c.gridx = 1; form.add(seedField, c);
        c.gridx = 2;
        JButton randomSeed = new JButton("随机种子");
        randomSeed.addActionListener(e -> seedField.setText(String.valueOf(
                Math.max(1, System.nanoTime() & 0x7FFFFFFFL))));
        form.add(randomSeed, c);

        c.gridx = 0; c.gridy = 1; form.add(new JLabel("宽 (km)"), c);
        c.gridx = 1; form.add(wField, c);
        c.gridx = 0; c.gridy = 2; form.add(new JLabel("高 (km)"), c);
        c.gridx = 1; form.add(hField, c);

        c.gridx = 0; c.gridy = 3; c.gridwidth = 3; form.add(seaLabel, c);
        c.gridy = 4; form.add(seaSlider, c);
        c.gridy = 5; form.add(fragLabel, c);
        c.gridy = 6; form.add(fragSlider, c);

        JPanel presets = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        presets.add(presetButton("整块大陆", 4000, 3000, 42, 10, wField, hField, seaSlider, fragSlider));
        presets.add(presetButton("群岛", 4000, 4000, 68, 85, wField, hField, seaSlider, fragSlider));
        presets.add(presetButton("地球", 40075, 20000, 71, 45, wField, hField, seaSlider, fragSlider));
        c.gridy = 7; form.add(presets, c);

        c.gridy = 8;
        form.add(new JLabel("<html><small>参考：1024 小世界 · 40075 地球周长 · 71% 海洋；"
                + "离散度 0=整块大陆，100%=满图碎岛</small></html>"), c);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton cancel = new JButton("取消");
        cancel.addActionListener(e -> dlg.dispose());
        JButton ok = new JButton("生成");
        ok.addActionListener(e -> {
            long seed;
            try { seed = Long.parseLong(seedField.getText().trim()); }
            catch (Exception ex) { seed = lastSeed; }
            float ww = parseFloat(wField.getText(), lastW);
            float hh = parseFloat(hField.getText(), lastH);
            float sea = seaSlider.getValue() / 100f;
            float frag = fragSlider.getValue() / 100f;
            ww = Math.min(ww, 40075f); hh = Math.min(hh, 40075f);
            lastSeed = seed; lastW = ww; lastH = hh; lastSea = sea; lastFrag = frag;
            model.generate(seed, ww, hh, sea, frag);
            canvas.resetView();
            updateStatus();
            dlg.dispose();
        });
        buttons.add(ok);
        buttons.add(cancel);

        dlg.add(form, BorderLayout.CENTER);
        dlg.add(buttons, BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(this);
        dlg.setVisible(true);
    }

    private JButton presetButton(final String name, final int w, final int h, final int sea,
                                 final int frag, final JTextField wf, final JTextField hf,
                                 final JSlider seaSlider, final JSlider fragSlider) {
        JButton b = new JButton(name);
        b.addActionListener(e -> {
            wf.setText(String.valueOf(w)); hf.setText(String.valueOf(h));
            seaSlider.setValue(sea); fragSlider.setValue(frag);
        });
        return b;
    }

    private float parseFloat(String s, float def) {
        try { return Math.max(64f, Float.parseFloat(s.trim())); }
        catch (Exception e) { return def; }
    }

    // ================= 文件操作 =================

    private void exportPng() {
        JFileChooser fc = new JFileChooser();
        fc.setFileFilter(new FileNameExtensionFilter("PNG 图片", "png"));
        fc.setSelectedFile(new File("map_" + model.seed + ".png"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File f = fc.getSelectedFile();
        if (!f.getName().toLowerCase().endsWith(".png")) f = new File(f.getParentFile(), f.getName() + ".png");
        try {
            ImageIO.write(canvas.exportImage(4096), "png", f);
            JOptionPane.showMessageDialog(this, "已导出：" + f.getAbsolutePath());
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "导出失败：" + ex.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void saveProject() {
        JFileChooser fc = new JFileChooser();
        fc.setFileFilter(new FileNameExtensionFilter("地图工程 (*.json)", "json"));
        fc.setSelectedFile(new File("map_" + model.seed + ".json"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File f = fc.getSelectedFile();
        if (!f.getName().toLowerCase().endsWith(".json")) f = new File(f.getParentFile(), f.getName() + ".json");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            w.write(model.toJson());
            JOptionPane.showMessageDialog(this, "已保存：" + f.getAbsolutePath());
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "保存失败：" + ex.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void openProject() {
        JFileChooser fc = new JFileChooser();
        fc.setFileFilter(new FileNameExtensionFilter("地图工程 (*.json)", "json"));
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            String json = new String(Files.readAllBytes(fc.getSelectedFile().toPath()), StandardCharsets.UTF_8);
            if (model.fromJson(json)) {
                canvas.resetView();
                updateStatus();
            } else {
                JOptionPane.showMessageDialog(this, "工程文件格式无效", "错误", JOptionPane.ERROR_MESSAGE);
            }
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "打开失败：" + ex.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
        }
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new MainFrame().setVisible(true));
    }
}
