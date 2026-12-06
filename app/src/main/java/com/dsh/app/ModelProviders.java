package com.dsh.app;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * 读写 dsh 的模型提供商配置。
 *
 * 配置位置：<rootfs>/root/.dsh/profiles/web/cordis.patch.yml 里 llm-pi-ai 那一段：
 *
 *   - id: llm-pi-ai
 *     name: "@deepseek-ai/dsh-llm-pi-ai"
 *     config:
 *       providers:
 *         <key>:
 *           displayName: ...
 *           apiKeyEnv: XXX_API_KEY
 *           api: openai-completions
 *           baseURL: https://...
 *           models:
 *             - id: ...
 *               name: ...
 *
 * 这里只做按行解析和按块增删，写完前先备份。
 */
public final class ModelProviders {

    public static final class Provider {
        public String key;
        public String displayName;
        public String apiKeyEnv;
        public String api;
        public String baseURL;
        public final List<String> modelIds = new ArrayList<>();

        public String summary() {
            StringBuilder sb = new StringBuilder();
            sb.append(displayName == null || displayName.isEmpty() ? key : displayName);
            sb.append("  ·  ").append(modelIds.isEmpty() ? "（未列模型）" : modelIds.get(0));
            return sb.toString();
        }
    }

    private ModelProviders() { }

    public static File patchFile(File rootfs) {
        return new File(rootfs, "root/.dsh/profiles/web/cordis.patch.yml");
    }

    /** 解析出所有 provider。找不到返回空表。 */
    public static List<Provider> list(File rootfs) {
        List<Provider> out = new ArrayList<>();
        File f = patchFile(rootfs);
        if (!f.isFile()) return out;
        List<String> lines;
        try {
            lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return out;
        }
        int providersAt = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).trim().equals("providers:")) { providersAt = i; break; }
        }
        if (providersAt < 0) return out;
        int baseIndent = indent(lines.get(providersAt));       // "providers:" 的缩进
        Provider cur = null;
        int curIndent = -1;
        for (int i = providersAt + 1; i < lines.size(); i++) {
            String raw = lines.get(i);
            String t = raw.trim();
            if (t.isEmpty()) continue;
            int ind = indent(raw);
            if (ind <= baseIndent) break;                       // 出了 providers 段
            // provider 的键行：缩进比 providers 深一级，且以冒号结尾
            if (cur == null || ind <= curIndent) {
                if (t.endsWith(":")) {
                    cur = new Provider();
                    cur.key = t.substring(0, t.length() - 1).trim();
                    curIndent = ind;
                    out.add(cur);
                }
                continue;
            }
            if (t.startsWith("displayName:")) cur.displayName = value(t);
            else if (t.startsWith("apiKeyEnv:")) cur.apiKeyEnv = value(t);
            else if (t.startsWith("api:")) cur.api = value(t);
            else if (t.startsWith("baseURL:")) cur.baseURL = value(t);
            else if (t.startsWith("- id:")) cur.modelIds.add(value(t.substring(4).trim()));
        }
        return out;
    }

    /** 追加一个 provider；已存在同名则替换该块。返回是否成功。 */
    public static boolean upsert(File rootfs, Provider p) {
        if (p == null || p.key == null || p.key.trim().isEmpty()) return false;
        File f = patchFile(rootfs);
        List<String> lines;
        try {
            lines = f.isFile() ? Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)
                    : new ArrayList<>();
        } catch (Exception e) {
            return false;
        }
        backup(f);
        removeBlock(lines, p.key);
        int providersAt = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).trim().equals("providers:")) { providersAt = i; break; }
        }
        String nl = "\n";
        if (providersAt < 0) {
            // 没有 llm-pi-ai 段：整段追加
            if (!lines.isEmpty() && !lines.get(lines.size() - 1).trim().isEmpty()) lines.add("");
            lines.add("- id: llm-pi-ai");
            lines.add("  name: \"@deepseek-ai/dsh-llm-pi-ai\"");
            lines.add("  config:");
            lines.add("    providers:");
            providersAt = lines.size() - 1;
        }
        int baseIndent = indent(lines.get(providersAt));
        String pad = " ".repeat(baseIndent + 2);
        List<String> block = new ArrayList<>();
        block.add(pad + p.key + ":");
        block.add(pad + "  displayName: " + (p.displayName == null ? p.key : p.displayName));
        if (p.apiKeyEnv != null && !p.apiKeyEnv.isEmpty())
            block.add(pad + "  apiKeyEnv: " + p.apiKeyEnv);
        block.add(pad + "  api: " + (p.api == null || p.api.isEmpty() ? "openai-completions" : p.api));
        block.add(pad + "  baseURL: " + p.baseURL);
        if (!p.modelIds.isEmpty()) {
            block.add(pad + "  models:");
            for (String m : p.modelIds) {
                block.add(pad + "    - id: " + m);
                block.add(pad + "      name: " + m);
            }
        }
        // 插在 providers 段的最后一个子行之后
        int insertAt = providersAt + 1;
        for (int i = providersAt + 1; i < lines.size(); i++) {
            String t = lines.get(i).trim();
            if (t.isEmpty()) continue;
            if (indent(lines.get(i)) <= baseIndent) break;
            insertAt = i + 1;
        }
        lines.addAll(insertAt, block);
        try {
            Files.write(f.toPath(), String.join(nl, lines).getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 删除一个 provider 块。 */
    public static boolean remove(File rootfs, String key) {
        File f = patchFile(rootfs);
        if (!f.isFile()) return false;
        List<String> lines;
        try {
            lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return false;
        }
        backup(f);
        boolean changed = removeBlock(lines, key);
        if (!changed) return false;
        try {
            Files.write(f.toPath(), String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean removeBlock(List<String> lines, String key) {
        int at = -1;
        int ind = -1;
        for (int i = 0; i < lines.size(); i++) {
            String t = lines.get(i).trim();
            if (t.equals(key + ":")) { at = i; ind = indent(lines.get(i)); break; }
        }
        if (at < 0) return false;
        int end = at + 1;
        while (end < lines.size()) {
            String t = lines.get(end).trim();
            if (t.isEmpty()) { end++; continue; }
            if (indent(lines.get(end)) <= ind) break;
            end++;
        }
        lines.subList(at, end).clear();
        return true;
    }

    private static void backup(File f) {
        try {
            if (f.isFile()) {
                File bak = new File(f.getAbsolutePath() + ".bak-fndsh");
                Files.copy(f.toPath(), bak.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception ignored) { }
    }

    private static String value(String line) {
        int c = line.indexOf(':');
        if (c < 0) return "";
        String v = line.substring(c + 1).trim();
        if (v.length() >= 2 && ((v.startsWith("\"") && v.endsWith("\""))
                || (v.startsWith("'") && v.endsWith("'")))) {
            v = v.substring(1, v.length() - 1);
        }
        return v;
    }

    private static int indent(String line) {
        int n = 0;
        while (n < line.length() && line.charAt(n) == ' ') n++;
        return n;
    }
}
