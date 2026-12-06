package com.dsh.app;

import android.graphics.Bitmap;
import android.graphics.Color;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

/**
 * 从一张图片里取色，生成 App 的主题令牌。
 *
 * 思路很土但够用：
 *   1. 缩到 48×48，逐像素统计（每通道压到 5 位，减少抖动）
 *   2. 出现最多的那一档当主色
 *   3. 饱和度 × 权重最高的那一档当强调色
 *   4. 主色压暗成三层底色，强调色提亮成文字/描边色
 */
public final class Palette {
    private static final String FILE = "palette.properties";

    public final int bg1, bg2, bg3, accent, accentSoft, text, dot;

    private Palette(int bg1, int bg2, int bg3, int accent, int accentSoft, int text, int dot) {
        this.bg1 = bg1;
        this.bg2 = bg2;
        this.bg3 = bg3;
        this.accent = accent;
        this.accentSoft = accentSoft;
        this.text = text;
        this.dot = dot;
    }

    /** 默认那套暖色（和现在界面一致），取色失败时用它兜底。 */
    static Palette fallback() {
        return new Palette(0xFF261A14, 0xFF2B1E17, 0xFF31221A,
                0xFFD9A24B, 0xFFE8C48A, 0xFFF1E7DA, 0xFFD9A24B);
    }

    static Palette fromBitmap(Bitmap src) {
        if (src == null) return fallback();
        Bitmap bmp = Bitmap.createScaledBitmap(src, 48, 48, true);
        int[] counts = new int[1 << 12];
        int[] sumR = new int[1 << 12], sumG = new int[1 << 12], sumB = new int[1 << 12];
        for (int y = 0; y < 48; y++) {
            for (int x = 0; x < 48; x++) {
                int c = bmp.getPixel(x, y);
                if (Color.alpha(c) < 16) continue;   // 透明像素不参与统计
                int r = Color.red(c), g = Color.green(c), b = Color.blue(c);
                int idx = ((r >> 4) << 8) | ((g >> 4) << 4) | (b >> 4);
                counts[idx]++;
                sumR[idx] += r; sumG[idx] += g; sumB[idx] += b;
            }
        }
        int bestIdx = 0, bestCount = -1, accentIdx = 0;
        float bestScore = -1f;
        for (int i = 0; i < counts.length; i++) {
            if (counts[i] == 0) continue;
            int r = sumR[i] / counts[i], g = sumG[i] / counts[i], b = sumB[i] / counts[i];
            if (counts[i] > bestCount) { bestCount = counts[i]; bestIdx = i; }
            float[] hsv = new float[3];
            Color.RGBToHSV(r, g, b, hsv);
            float score = hsv[1] * hsv[2] * (float) Math.log(1 + counts[i]);
            if (score > bestScore) { bestScore = score; accentIdx = i; }
        }
        int dr = sumR[bestIdx] / Math.max(1, counts[bestIdx]);
        int dg = sumG[bestIdx] / Math.max(1, counts[bestIdx]);
        int db = sumB[bestIdx] / Math.max(1, counts[bestIdx]);
        int ar = sumR[accentIdx] / Math.max(1, counts[accentIdx]);
        int ag = sumG[accentIdx] / Math.max(1, counts[accentIdx]);
        int ab = sumB[accentIdx] / Math.max(1, counts[accentIdx]);

        // 照片太素（几乎无彩）时，量化出来的主色就是中性灰，
        // 玻璃底压在白照片上会变成一片浅灰，字反而看不清 —— 这种情况直接用默认配色，
        // 壁纸照样是用户那张，只是界面回到那套暖色。
        float[] dHsv = new float[3];
        Color.RGBToHSV(dr, dg, db, dHsv);
        if (dHsv[1] < 0.12f) {
            // 主色太灰时，改用「有颜色像素里出现最多的那个」的色相：
            // 统计时只算饱和度、明度都不低的像素，避开阴影和白色背景
            int hueBin = -1, hueCount = 0;
            int[] hueHist = new int[24];
            for (int y = 0; y < 48; y++) {
                for (int x = 0; x < 48; x++) {
                    int c = bmp.getPixel(x, y);
                    float[] h = new float[3];
                    Color.RGBToHSV(Color.red(c), Color.green(c), Color.blue(c), h);
                    if (h[1] < 0.25f || h[2] < 0.20f) continue;
                    int bin = ((int) (h[0] / 15f)) % 24;
                    hueHist[bin]++;
                }
            }
            for (int i = 0; i < 24; i++) {
                if (hueHist[i] > hueCount) { hueCount = hueHist[i]; hueBin = i; }
            }
            if (hueCount <= 0) return fallback();    // 没有彩色像素，回落默认暖色
            float hue = hueBin * 15f + 7.5f;
            int c2 = Color.HSVToColor(new float[]{hue, 0.34f, 0.22f});
            dr = Color.red(c2);
            dg = Color.green(c2);
            db = Color.blue(c2);
        }
        // 底色：主色压到很暗，保留一点原图色相
        int bg1 = tint(dr, dg, db, 0.14f);
        int bg2 = tint(dr, dg, db, 0.18f);
        int bg3 = tint(dr, dg, db, 0.22f);
        // 强调色：必须够亮，否则黑底上看不见
        float[] hsv = new float[3];
        Color.RGBToHSV(ar, ag, ab, hsv);
        if (hsv[1] < 0.20f) hsv[0] = 38f;      // 也偏素就给金色相
        hsv[1] = Math.max(0.45f, Math.min(0.85f, hsv[1]));
        hsv[2] = Math.max(0.72f, hsv[2]);
        int accent = Color.HSVToColor(hsv);
        int accentSoft = Color.HSVToColor(new float[]{hsv[0], hsv[1] * 0.55f, Math.min(1f, hsv[2] * 1.12f)});
        int text = Color.HSVToColor(new float[]{hsv[0], 0.10f, 0.95f});
        return new Palette(bg1, bg2, bg3, accent, accentSoft, text, accent);
    }

    private static int tint(int r, int g, int b, float v) {
        float[] hsv = new float[3];
        Color.RGBToHSV(r, g, b, hsv);
        return Color.HSVToColor(new float[]{hsv[0], Math.min(1f, hsv[1] * 1.1f), v});
    }

    static Palette load(File dir) {
        File f = new File(dir, FILE);
        if (!f.isFile()) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            Properties p = new Properties();
            p.load(in);
            return new Palette(
                    (int) Long.parseLong(p.getProperty("bg1", "ff261a14"), 16),
                    (int) Long.parseLong(p.getProperty("bg2", "ff2b1e17"), 16),
                    (int) Long.parseLong(p.getProperty("bg3", "ff31221a"), 16),
                    (int) Long.parseLong(p.getProperty("accent", "ffd9a24b"), 16),
                    (int) Long.parseLong(p.getProperty("accentSoft", "ffe8c48a"), 16),
                    (int) Long.parseLong(p.getProperty("text", "fff1e7da"), 16),
                    (int) Long.parseLong(p.getProperty("dot", "ffd9a24b"), 16));
        } catch (Exception e) {
            return null;
        }
    }

    void save(File dir) {
        Properties p = new Properties();
        p.setProperty("bg1", hex(bg1));
        p.setProperty("bg2", hex(bg2));
        p.setProperty("bg3", hex(bg3));
        p.setProperty("accent", hex(accent));
        p.setProperty("accentSoft", hex(accentSoft));
        p.setProperty("text", hex(text));
        p.setProperty("dot", hex(dot));
        try (FileOutputStream out = new FileOutputStream(new File(dir, FILE))) {
            p.store(out, "从图片里取的色");
        } catch (Exception ignored) {
        }
    }

    private static String hex(int c) {
        return String.format(java.util.Locale.US, "%08x", c);
    }

    private static String rgba(int c, float alpha) {
        return String.format(java.util.Locale.US, "rgba(%d, %d, %d, %.2f)",
                Color.red(c), Color.green(c), Color.blue(c), alpha);
    }

    String cssPlaceholder() { return rgba(text, 0.55f); }

    String cssCardSoft() { return rgba(bg1, 0.62f); }

    /** 正文文字色：底色暗就给浅字，底色亮就给深字。 */
    String cssBodyText() {
        float[] h = new float[3];
        Color.RGBToHSV((bg1 >> 16) & 0xFF, (bg1 >> 8) & 0xFF, bg1 & 0xFF, h);
        boolean dark = h[2] < 0.55f;
        return dark ? rgba(text, 0.92f) : "rgba(28, 22, 18, 0.92)";
    }

    String cssCard() { return rgba(bg1, 0.90f); }
    String cssCard2() { return rgba(bg2, 0.94f); }
    String cssPanel() { return rgba(bg1, 0.93f); }
    String cssVeil() { return rgba(bg1, 0.42f); }

    String cssBgBg() { return rgba(bg1, 0.94f); }
    String cssAccentSoft() { return rgba(accentSoft, 1f); }
    String cssNeutral00() { return rgba(bg3, 1f); }

    String cssBg1() { return rgba(bg1, 0.90f); }
    String cssBg2() { return rgba(bg2, 0.93f); }
    String cssBg3() { return rgba(bg3, 0.95f); }
    String cssAccent() { return rgba(accent, 1f); }
    String cssText() { return rgba(text, 1f); }

    /** 生成要注入的 CSS：只覆盖配色令牌，其余交给原来的主题。 */
    String css() {
        StringBuilder sb = new StringBuilder();
        sb.append("html,body,:root{")
                .append("--dsw-alias-bg-layer-1:").append(rgba(bg1, 0.90f)).append(" !important;")
                .append("--dsw-alias-bg-layer-2:").append(rgba(bg2, 0.93f)).append(" !important;")
                .append("--dsw-alias-bg-layer-3:").append(rgba(bg3, 0.95f)).append(" !important;")
                .append("--dsw-menu-surface-fill:").append(rgba(bg2, 0.93f)).append(" !important;")
                .append("--dsw-alias-brand-primary:").append(rgba(accent, 1f)).append(" !important;")
                .append("--dsw-alias-text-1:").append(rgba(text, 1f)).append(" !important;")
                .append("--dsw-alias-file-diff-added-bg:").append(rgba(accent, 0.16f)).append(" !important;")
                .append("}");
        sb.append("[class*=\"_primary\"],[class*=\"_accent\"]{color:").append(rgba(accent, 1f)).append("!important;}");
        return sb.toString();
    }
}
