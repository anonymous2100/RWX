import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * RW3D-ModelStudio 数据模型定义、models.txt 无损解析/序列化、零依赖 JSON 编解码器
 * 以及内置参数化军工单位生成模板集合。
 *
 * <p>采用默认包（无 package）编写，以便与 RW3D-1.4.11 的 {@code runtime/classes}
 * 中的核心渲染类处于同一包作用域并直接打包进 {@code custom_classes/} 复用。</p>
 */
public final class ModelStudioSpec {

    /** 禁止实例化工具类。 */
    private ModelStudioSpec() {}

    // =========================================================================
    // models.txt 无损数据结构（171 行完整往返零差异）
    // =========================================================================

    /**
     * 单个挂点配置（对应 models.txt 第 7 列中以分号 {@code ;} 分隔的一条记录）。
     * 字段顺序：类型,贴图路径,X偏移,Y偏移,炮塔编号,旋转角,缩放,腿部贴图,机械臂编号,关节X,关节Y
     */
    public static final class PieceEntry {
        /** 挂点类型：turret（炮塔）、arm（机械臂/门/旋翼）、leg（腿）、claw（爪）。 */
        public String type = "turret";
        /** 部件 2D 贴图相对路径（相对于 runtime/）。 */
        public String sprite = "";
        /** 相对于单位中心的 X 偏移量（2D 像素单位）。 */
        public String x = "0";
        /** 相对于单位中心的 Y 偏移量（2D 像素单位）。 */
        public String y = "0";
        /** 绑定的原版炮塔槽位索引（-1 表示非炮塔或装饰件）。 */
        public String index = "0";
        /** 初始旋转角度（度）。 */
        public String rot = "0";
        /** 部件局部缩放系数。 */
        public String scale = "1";
        /** 腿部/爪部关联的连杆贴图路径（可为空）。 */
        public String legSprite = "";
        /** 机械臂或腿部动画编号（-1 表示不使用）。 */
        public String armIndex = "-1";
        /** 腿部/机械臂髋关节 X 坐标。 */
        public String hipX = "0.0";
        /** 腿部/机械臂髋关节 Y 坐标。 */
        public String hipY = "0.0";
        /** 原始记录的字段数量（8~11），序列化时保持原列数以实现零差异往返。 */
        public int rawFieldCount = 11;

        /** 默认构造方法，创建空的炮塔挂点。 */
        public PieceEntry() {}

        /**
         * 深拷贝构造方法，用于在工作副本与原始基线之间隔离编辑状态。
         *
         * @param o 源挂点记录
         */
        public PieceEntry(PieceEntry o) {
            this.type = o.type;
            this.sprite = o.sprite;
            this.x = o.x;
            this.y = o.y;
            this.index = o.index;
            this.rot = o.rot;
            this.scale = o.scale;
            this.legSprite = o.legSprite;
            this.armIndex = o.armIndex;
            this.hipX = o.hipX;
            this.hipY = o.hipY;
            this.rawFieldCount = o.rawFieldCount;
        }

        /**
         * 从逗号分隔的挂点字符串解析 {@link PieceEntry}。
         *
         * @param s 原始挂点字符串
         * @return 解析后的挂点对象
         */
        public static PieceEntry parse(String s) {
            String[] f = s.split(",", -1);
            PieceEntry p = new PieceEntry();
            p.rawFieldCount = Math.max(8, f.length);
            if (f.length > 0) p.type = f[0];
            if (f.length > 1) p.sprite = f[1];
            if (f.length > 2) p.x = f[2];
            if (f.length > 3) p.y = f[3];
            if (f.length > 4) p.index = f[4];
            if (f.length > 5) p.rot = f[5];
            if (f.length > 6) p.scale = f[6];
            if (f.length > 7) p.legSprite = f[7];
            if (f.length > 8) p.armIndex = f[8];
            if (f.length > 9) p.hipX = f[9];
            if (f.length > 10) p.hipY = f[10];
            return p;
        }

        /**
         * 序列化为逗号分隔字符串，按 {@link #rawFieldCount} 保留原始字段长度。
         *
         * @return 挂点文本行
         */
        public String serialize() {
            if (rawFieldCount >= 11) {
                return String.join(",", type, sprite, x, y, index, rot, scale, legSprite, armIndex, hipX, hipY);
            }
            if (rawFieldCount == 10) {
                return String.join(",", type, sprite, x, y, index, rot, scale, legSprite, armIndex, hipX);
            }
            if (rawFieldCount == 9) {
                return String.join(",", type, sprite, x, y, index, rot, scale, legSprite, armIndex);
            }
            return String.join(",", type, sprite, x, y, index, rot, scale, legSprite);
        }

        /**
         * 转换为 RW3D {@code Models$Piece} 构造器所需的字符串数组。
         *
         * @return 字段数组
         */
        public String[] toArray() {
            return serialize().split(",", -1);
        }

        @Override
        public String toString() {
            String file = sprite;
            int idx = Math.max(file.lastIndexOf('/'), file.lastIndexOf('\\'));
            if (idx >= 0) file = file.substring(idx + 1);
            return type + " [" + x + ", " + y + "] " + file;
        }
    }

    /**
     * 单位条目配置（对应 models.txt 中的一整行）。
     * 原始文件存在 7 列（无 turnBody）和 8 列（含 turnBody）两种格式，均完整保留。
     */
    public static final class ModelsTxtEntry {
        /** 单位唯一 ID（如 tank、heavytank、experimentalspider）。 */
        public String id = "";
        /** 主体 2D 贴图路径。 */
        public String sprite = "";
        /** 主体贴图帧数。 */
        public String frames = "1";
        /** 整体缩放系数（文本形式，保留原始小数格式）。 */
        public String scale = "1";
        /** 底板或背板贴图路径（部分工厂/矿井使用）。 */
        public String backSprite = "";
        /** 击毁残骸贴图路径。 */
        public String deadSprite = "";
        /** 附属挂点列表（炮塔、机械臂、腿部等）。 */
        public List<PieceEntry> pieces = new ArrayList<>();
        /** 是否允许车身随目标转向（true/false）。 */
        public String turnBody = "false";
        /** 原始行是否包含第 8 列 {@code turnBody}，用于无损写回。 */
        public boolean hasTurnBody = true;

        /** 默认构造方法。 */
        public ModelsTxtEntry() {}

        /**
         * 深拷贝构造方法。
         *
         * @param o 源条目
         */
        public ModelsTxtEntry(ModelsTxtEntry o) {
            this.id = o.id;
            this.sprite = o.sprite;
            this.frames = o.frames;
            this.scale = o.scale;
            this.backSprite = o.backSprite;
            this.deadSprite = o.deadSprite;
            for (PieceEntry p : o.pieces) this.pieces.add(new PieceEntry(p));
            this.turnBody = o.turnBody;
            this.hasTurnBody = o.hasTurnBody;
        }

        /**
         * 解析 models.txt 中的单行文本。
         *
         * @param line 以 {@code |} 分隔的原始配置行
         * @return 解析后的单位配置对象
         */
        public static ModelsTxtEntry parse(String line) {
            String[] cols = line.split("\\|", -1);
            ModelsTxtEntry e = new ModelsTxtEntry();
            if (cols.length > 0) e.id = cols[0];
            if (cols.length > 1) e.sprite = cols[1];
            if (cols.length > 2) e.frames = cols[2];
            if (cols.length > 3) e.scale = cols[3];
            if (cols.length > 4) e.backSprite = cols[4];
            if (cols.length > 5) e.deadSprite = cols[5];
            if (cols.length > 6 && !cols[6].isEmpty()) {
                for (String ps : cols[6].split(";", -1)) {
                    if (!ps.isEmpty()) e.pieces.add(PieceEntry.parse(ps));
                }
            }
            if (cols.length >= 8) {
                e.hasTurnBody = true;
                e.turnBody = cols[7];
            } else {
                e.hasTurnBody = false;
                e.turnBody = "false";
            }
            return e;
        }

        /**
         * 序列化为 models.txt 标准行格式。
         *
         * @return 竖线分隔的配置行
         */
        public String serialize() {
            StringBuilder pj = new StringBuilder();
            for (int i = 0; i < pieces.size(); i++) {
                if (i > 0) pj.append(';');
                pj.append(pieces.get(i).serialize());
            }
            if (hasTurnBody) {
                return String.join("|", id, sprite, frames, scale, backSprite, deadSprite, pj.toString(), turnBody);
            }
            return String.join("|", id, sprite, frames, scale, backSprite, deadSprite, pj.toString());
        }

        /**
         * 转换为 {@code Models.catalog} 内存字典所需的字符串数组。
         *
         * @return 列数组
         */
        public String[] toCatalogArray() {
            return serialize().split("\\|", -1);
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof ModelsTxtEntry)) return false;
            return this.serialize().equals(((ModelsTxtEntry) o).serialize());
        }

        @Override
        public int hashCode() {
            return serialize().hashCode();
        }
    }

    /**
     * 按原始行顺序读取 {@code models.txt}。
     *
     * @param file {@code models.txt} 文件路径
     * @return 保持插入顺序的单位配置映射表
     * @throws IOException 文件读取失败时抛出
     */
    public static LinkedHashMap<String, ModelsTxtEntry> readModelsTxt(Path file) throws IOException {
        LinkedHashMap<String, ModelsTxtEntry> map = new LinkedHashMap<>();
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        for (String line : lines) {
            if (line.isEmpty()) continue;
            ModelsTxtEntry e = ModelsTxtEntry.parse(line);
            map.put(e.id, e);
        }
        return map;
    }

    /**
     * 将单位配置映射表写回 {@code models.txt}（UTF-8 编码）。
     *
     * @param file    目标文件路径
     * @param entries 单位配置映射表
     * @throws IOException 文件写入失败时抛出
     */
    public static void writeModelsTxt(Path file, Map<String, ModelsTxtEntry> entries) throws IOException {
        List<String> lines = new ArrayList<>(entries.size());
        for (ModelsTxtEntry e : entries.values()) {
            lines.add(e.serialize());
        }
        Files.write(file, lines, StandardCharsets.UTF_8);
    }

    // =========================================================================
    // 自定义 3D 模型覆盖规范（存储在 runtime/custom_models/<单位ID>.json）
    // =========================================================================

    /** 支持的 3D 部件几何类型（复用 RW3D 内置军工原语 + 外部 OBJ）。 */
    public static final String[] PART_TYPES = {
        "block", "plate", "cylinder", "cone", "dome", "beam",
        "slab", "hatch", "grille", "optic", "headlight", "aerial", "chimney", "caution", "obj"
    };

    /** 支持的 RW3D 预设颜色名称（与 {@code Models} 静态颜色常量一致）。 */
    public static final String[] COLOR_PRESETS = {
        "STEEL", "DARK", "TRACK", "EDGE", "IVORY", "LIGHT", "GLASS", "GOLD", "HOT", "CUSTOM"
    };

    /**
     * 单个自定义 3D 部件的几何、变换与材质属性定义。
     */
    public static final class PartSpec {
        /** 部件显示名称（用于编辑器列表识别与 OBJ 对象命名）。 */
        public String name = "部件";
        /** 几何原语类型，取自 {@link #PART_TYPES}。 */
        public String type = "block";
        /** 挂接部位：{@code body}（跟随车身）或 {@code turret}（跟随炮塔旋转）。 */
        public String attach = "body";
        /** 部件局部位置偏移 X/Y/Z。 */
        public double x = 0, y = 0, z = 0;
        /** 部件尺寸参数：宽/直径 W、长度 L、高度 H。 */
        public double w = 6, l = 8, h = 4;
        /** 部件欧拉旋转角度（度），依次绕 X/Y/Z 轴旋转。 */
        public double rx = 0, ry = 0, rz = 0;
        /** 预设颜色名称，取自 {@link #COLOR_PRESETS}。 */
        public String colorPreset = "STEEL";
        /** 当 {@link #colorPreset} 为 {@code CUSTOM} 时使用的 24 位 RGB 颜色值。 */
        public int customRgb = 0x676B69;
        /** 阵营涂装染色权重（0.0=不染色，1.0=完全跟随阵营色）。 */
        public double teamWeight = 0.0;
        /** 材质粗糙度（0.05~0.98），影响 {@code hull.frag} 高光宽度。 */
        public double roughness = 0.45;
        /** 自发光强度（0.0~1.0；玻璃材质通常设为 0.2 触发专用分支）。 */
        public double emissive = 0.0;
        /** 当 {@link #type} 为 {@code obj} 时引用的外部 OBJ 文件路径或文件名。 */
        public String objFile = "";
        /** 是否启用并渲染此部件。 */
        public boolean enabled = true;

        /** 默认构造方法。 */
        public PartSpec() {}

        /**
         * 便捷构造方法，用于模板生成。
         */
        public PartSpec(String name, String type, String attach,
                        double x, double y, double z,
                        double w, double l, double h,
                        String colorPreset) {
            this.name = name;
            this.type = type;
            this.attach = attach;
            this.x = x; this.y = y; this.z = z;
            this.w = w; this.l = l; this.h = h;
            this.colorPreset = colorPreset;
        }

        /**
         * 深拷贝构造方法。
         *
         * @param o 源部件
         */
        public PartSpec(PartSpec o) {
            this.name = o.name;
            this.type = o.type;
            this.attach = o.attach;
            this.x = o.x; this.y = o.y; this.z = o.z;
            this.w = o.w; this.l = o.l; this.h = o.h;
            this.rx = o.rx; this.ry = o.ry; this.rz = o.rz;
            this.colorPreset = o.colorPreset;
            this.customRgb = o.customRgb;
            this.teamWeight = o.teamWeight;
            this.roughness = o.roughness;
            this.emissive = o.emissive;
            this.objFile = o.objFile;
            this.enabled = o.enabled;
        }

        /** 链式设置阵营涂装权重。 */
        public PartSpec team(double tw) { this.teamWeight = tw; return this; }
        /** 链式设置欧拉旋转角度（度）。 */
        public PartSpec rot(double rx, double ry, double rz) { this.rx = rx; this.ry = ry; this.rz = rz; return this; }
        /** 链式设置自发光强度。 */
        public PartSpec glow(double e) { this.emissive = e; return this; }
        /** 链式设置表面粗糙度。 */
        public PartSpec rough(double r) { this.roughness = r; return this; }
        /** 链式设置自定义 RGB 颜色并切换预设为 CUSTOM。 */
        public PartSpec rgb(int c) { this.colorPreset = "CUSTOM"; this.customRgb = c; return this; }

        /**
         * 将预设名称解析为与 RW3D {@code Models} 一致的 24 位 RGB 整数颜色。
         *
         * @return 24 位 RGB 整数值
         */
        public int resolveRgb() {
            switch (colorPreset) {
                case "DARK":  return 2106147;
                case "TRACK": return 3356472;
                case "STEEL": return 6777705;
                case "EDGE":  return 9672076;
                case "IVORY": return 13026477;
                case "LIGHT": return 10151653;
                case "GLASS": return 1721172;
                case "GOLD":  return 13211720;
                case "HOT":   return 16739378;
                default:      return customRgb & 0xFFFFFF;
            }
        }

        @Override
        public String toString() {
            return (enabled ? "" : "[隐藏] ") + name + " (" + type + " · " + ("turret".equals(attach) ? "炮塔" : "机身") + ")";
        }
    }

    /**
     * 某个单位的完整自定义 3D 模型覆盖定义。
     * 支持整体变换微调、叠加扩展部件或完全替换原版 3D 模型。
     */
    public static final class CustomModelDef {
        /** 绑定的目标单位 ID。 */
        public String unitId = "";
        /** 是否完全替换原版 3D 模型（false 表示在原版模型上叠加变换和自定义部件）。 */
        public boolean replaceBase = false;
        /** 整体三轴缩放系数。 */
        public double scaleX = 1.0, scaleY = 1.0, scaleZ = 1.0;
        /** 整体三轴位置偏移量。 */
        public double offsetX = 0.0, offsetY = 0.0, offsetZ = 0.0;
        /** 整体绕 Z 轴偏航修正角（度）。 */
        public double yawOffset = 0.0;
        /** 自定义 3D 部件列表。 */
        public List<PartSpec> parts = new ArrayList<>();

        /** 默认构造方法。 */
        public CustomModelDef() {}

        /**
         * 指定单位 ID 的构造方法。
         *
         * @param unitId 目标单位 ID
         */
        public CustomModelDef(String unitId) {
            this.unitId = unitId;
        }

        /**
         * 深拷贝构造方法。
         *
         * @param o 源模型定义
         */
        public CustomModelDef(CustomModelDef o) {
            this.unitId = o.unitId;
            this.replaceBase = o.replaceBase;
            this.scaleX = o.scaleX; this.scaleY = o.scaleY; this.scaleZ = o.scaleZ;
            this.offsetX = o.offsetX; this.offsetY = o.offsetY; this.offsetZ = o.offsetZ;
            this.yawOffset = o.yawOffset;
            for (PartSpec p : o.parts) this.parts.add(new PartSpec(p));
        }

        /**
         * 序列化为格式化的 UTF-8 JSON 字符串。
         *
         * @return JSON 文本
         */
        public String toJson() {
            StringBuilder sb = new StringBuilder();
            sb.append("{\n");
            sb.append("  \"unitId\": ").append(jsonStr(unitId)).append(",\n");
            sb.append("  \"replaceBase\": ").append(replaceBase).append(",\n");
            sb.append("  \"scaleX\": ").append(fmt(scaleX)).append(",\n");
            sb.append("  \"scaleY\": ").append(fmt(scaleY)).append(",\n");
            sb.append("  \"scaleZ\": ").append(fmt(scaleZ)).append(",\n");
            sb.append("  \"offsetX\": ").append(fmt(offsetX)).append(",\n");
            sb.append("  \"offsetY\": ").append(fmt(offsetY)).append(",\n");
            sb.append("  \"offsetZ\": ").append(fmt(offsetZ)).append(",\n");
            sb.append("  \"yawOffset\": ").append(fmt(yawOffset)).append(",\n");
            sb.append("  \"parts\": [\n");
            for (int i = 0; i < parts.size(); i++) {
                PartSpec p = parts.get(i);
                sb.append("    {\n");
                sb.append("      \"name\": ").append(jsonStr(p.name)).append(",\n");
                sb.append("      \"type\": ").append(jsonStr(p.type)).append(",\n");
                sb.append("      \"attach\": ").append(jsonStr(p.attach)).append(",\n");
                sb.append("      \"x\": ").append(fmt(p.x)).append(",\n");
                sb.append("      \"y\": ").append(fmt(p.y)).append(",\n");
                sb.append("      \"z\": ").append(fmt(p.z)).append(",\n");
                sb.append("      \"w\": ").append(fmt(p.w)).append(",\n");
                sb.append("      \"l\": ").append(fmt(p.l)).append(",\n");
                sb.append("      \"h\": ").append(fmt(p.h)).append(",\n");
                sb.append("      \"rx\": ").append(fmt(p.rx)).append(",\n");
                sb.append("      \"ry\": ").append(fmt(p.ry)).append(",\n");
                sb.append("      \"rz\": ").append(fmt(p.rz)).append(",\n");
                sb.append("      \"colorPreset\": ").append(jsonStr(p.colorPreset)).append(",\n");
                sb.append("      \"customRgb\": ").append(p.customRgb & 0xFFFFFF).append(",\n");
                sb.append("      \"teamWeight\": ").append(fmt(p.teamWeight)).append(",\n");
                sb.append("      \"roughness\": ").append(fmt(p.roughness)).append(",\n");
                sb.append("      \"emissive\": ").append(fmt(p.emissive)).append(",\n");
                sb.append("      \"objFile\": ").append(jsonStr(p.objFile == null ? "" : p.objFile)).append(",\n");
                sb.append("      \"enabled\": ").append(p.enabled).append("\n");
                sb.append("    }").append(i + 1 < parts.size() ? "," : "").append("\n");
            }
            sb.append("  ]\n");
            sb.append("}\n");
            return sb.toString();
        }

        /**
         * 从 JSON 字符串反序列化为 {@link CustomModelDef}。
         *
         * @param json JSON 文本
         * @return 模型覆盖定义对象
         */
        @SuppressWarnings("unchecked")
        public static CustomModelDef fromJson(String json) {
            Map<String, Object> m = (Map<String, Object>) new JsonParser(json).parse();
            CustomModelDef d = new CustomModelDef();
            d.unitId = str(m.get("unitId"), "");
            d.replaceBase = bool(m.get("replaceBase"), false);
            d.scaleX = num(m.get("scaleX"), 1.0);
            d.scaleY = num(m.get("scaleY"), 1.0);
            d.scaleZ = num(m.get("scaleZ"), 1.0);
            d.offsetX = num(m.get("offsetX"), 0.0);
            d.offsetY = num(m.get("offsetY"), 0.0);
            d.offsetZ = num(m.get("offsetZ"), 0.0);
            d.yawOffset = num(m.get("yawOffset"), 0.0);
            Object pl = m.get("parts");
            if (pl instanceof List) {
                for (Object item : (List<Object>) pl) {
                    if (!(item instanceof Map)) continue;
                    Map<String, Object> pm = (Map<String, Object>) item;
                    PartSpec p = new PartSpec();
                    p.name = str(pm.get("name"), "part");
                    p.type = str(pm.get("type"), "block");
                    p.attach = str(pm.get("attach"), "body");
                    p.x = num(pm.get("x"), 0);
                    p.y = num(pm.get("y"), 0);
                    p.z = num(pm.get("z"), 0);
                    p.w = num(pm.get("w"), 6);
                    p.l = num(pm.get("l"), 8);
                    p.h = num(pm.get("h"), 4);
                    p.rx = num(pm.get("rx"), 0);
                    p.ry = num(pm.get("ry"), 0);
                    p.rz = num(pm.get("rz"), 0);
                    p.colorPreset = str(pm.get("colorPreset"), "STEEL");
                    p.customRgb = (int) Math.round(num(pm.get("customRgb"), 0x676B69));
                    p.teamWeight = num(pm.get("teamWeight"), 0.0);
                    p.roughness = num(pm.get("roughness"), 0.45);
                    p.emissive = num(pm.get("emissive"), 0.0);
                    p.objFile = str(pm.get("objFile"), "");
                    p.enabled = bool(pm.get("enabled"), true);
                    d.parts.add(p);
                }
            }
            return d;
        }

        /**
         * 从磁盘 JSON 文件读取模型定义。
         *
         * @param file JSON 文件路径
         * @return 模型覆盖定义对象
         * @throws IOException 读取失败时抛出
         */
        public static CustomModelDef load(Path file) throws IOException {
            return fromJson(Files.readString(file, StandardCharsets.UTF_8));
        }

        /**
         * 将模型定义保存为 UTF-8 JSON 文件，自动创建父目录。
         *
         * @param file 目标 JSON 文件路径
         * @throws IOException 写入失败时抛出
         */
        public void save(Path file) throws IOException {
            if (file.getParent() != null) Files.createDirectories(file.getParent());
            Files.writeString(file, toJson(), StandardCharsets.UTF_8);
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof CustomModelDef)) return false;
            return this.toJson().equals(((CustomModelDef) o).toJson());
        }

        @Override
        public int hashCode() {
            return toJson().hashCode();
        }
    }

    // =========================================================================
    // 内置参数化军工单位生成模板
    // =========================================================================

    /** 内置模板名称列表。 */
    public static final String[] TEMPLATES = {
        "重型主战坦克",
        "双联自行火炮",
        "双足机甲",
        "武装直升机",
        "重型驱逐舰",
        "自动防御炮台",
        "空模板"
    };

    /**
     * 根据模板名称一键生成多部件程序化 3D 单位模型定义。
     * 注意：RW3D 中圆柱体与圆锥体沿 +Z 方向生长，绕 X 轴旋转 -90° 后指向车头 +Y 方向。
     *
     * @param templateName 模板名称（取自 {@link #TEMPLATES}）
     * @param unitId       目标单位 ID
     * @return 生成的自定义模型定义
     */
    public static CustomModelDef generateTemplate(String templateName, String unitId) {
        CustomModelDef d = new CustomModelDef(unitId);
        d.replaceBase = true;
        switch (templateName) {
            case "重型主战坦克":
                // 底盘与履带组件
                d.parts.add(new PartSpec("左履带组", "block", "body", -8.5, 0, 0, 4.5, 22, 4.2, "TRACK"));
                d.parts.add(new PartSpec("右履带组", "block", "body", 8.5, 0, 0, 4.5, 22, 4.2, "TRACK"));
                d.parts.add(new PartSpec("左裙甲", "plate", "body", -10.8, 0, 2.2, 0.9, 20.5, 2.6, "STEEL").team(0.6));
                d.parts.add(new PartSpec("右裙甲", "plate", "body", 10.8, 0, 2.2, 0.9, 20.5, 2.6, "STEEL").team(0.6));
                d.parts.add(new PartSpec("主车体", "block", "body", 0, 0, 2.0, 14.5, 20.0, 4.2, "STEEL").team(0.35));
                d.parts.add(new PartSpec("首上装甲", "slab", "body", 0, 9.6, 2.4, 13.8, 5.5, 3.0, "EDGE").rot(-18, 0, 0).team(0.25));
                d.parts.add(new PartSpec("动力舱格栅", "grille", "body", 0, -6.2, 6.2, 9.5, 5.5, 0.8, "DARK"));
                d.parts.add(new PartSpec("前灯左", "headlight", "body", -5.2, 10.6, 5.0, 1.4, 1.2, 1.0, "LIGHT").glow(0.85));
                d.parts.add(new PartSpec("前灯右", "headlight", "body", 5.2, 10.6, 5.0, 1.4, 1.2, 1.0, "LIGHT").glow(0.85));
                // 旋转炮塔与主炮组件（炮管起点 y=6.2 紧贴炮盾）
                d.parts.add(new PartSpec("炮塔座圈", "cylinder", "turret", 0, 0.5, 6.2, 5.6, 5.6, 1.1, "DARK"));
                d.parts.add(new PartSpec("主炮塔", "block", "turret", 0, -0.4, 6.8, 10.8, 12.2, 3.8, "STEEL").team(0.7));
                d.parts.add(new PartSpec("炮塔顶盖", "hatch", "turret", -2.2, -1.2, 10.6, 2.6, 2.6, 0.8, "EDGE"));
                d.parts.add(new PartSpec("车长观瞄", "optic", "turret", 2.8, 1.8, 10.6, 2.2, 2.2, 1.6, "GLASS").glow(0.2));
                d.parts.add(new PartSpec("炮盾", "block", "turret", 0, 5.9, 7.6, 4.2, 2.2, 2.4, "DARK"));
                d.parts.add(new PartSpec("主炮管", "cylinder", "turret", 0, 6.2, 8.7, 1.3, 1.3, 15.5, "DARK").rot(-90, 0, 0));
                d.parts.add(new PartSpec("炮口抽烟器", "cylinder", "turret", 0, 10.5, 8.7, 2.1, 2.1, 3.6, "EDGE").rot(-90, 0, 0));
                d.parts.add(new PartSpec("通讯天线", "aerial", "turret", -4.2, -5.0, 10.5, 0.3, 0.3, 8.5, "DARK"));
                break;

            case "双联自行火炮":
                d.parts.add(new PartSpec("左履带", "block", "body", -9.0, 0, 0, 4.8, 25.0, 4.5, "TRACK"));
                d.parts.add(new PartSpec("右履带", "block", "body", 9.0, 0, 0, 4.8, 25.0, 4.5, "TRACK"));
                d.parts.add(new PartSpec("加重底盘", "block", "body", 0, 0, 2.0, 15.0, 24.0, 4.8, "STEEL").team(0.25));
                d.parts.add(new PartSpec("驻锄左", "block", "body", -6.5, -13.5, 0.2, 2.8, 4.0, 2.8, "EDGE"));
                d.parts.add(new PartSpec("驻锄右", "block", "body", 6.5, -13.5, 0.2, 2.8, 4.0, 2.8, "EDGE"));
                d.parts.add(new PartSpec("驾驶室", "block", "body", 0, 8.2, 6.4, 9.0, 5.2, 3.2, "STEEL").team(0.55));
                d.parts.add(new PartSpec("防弹风挡", "plate", "body", 0, 10.9, 7.2, 7.4, 0.6, 1.8, "GLASS").glow(0.2));
                d.parts.add(new PartSpec("火炮转台", "cylinder", "turret", 0, -2.5, 6.5, 6.8, 6.8, 1.8, "DARK"));
                d.parts.add(new PartSpec("大号炮塔", "block", "turret", 0, -3.0, 8.0, 12.6, 13.0, 5.2, "STEEL").team(0.65));
                d.parts.add(new PartSpec("左榴弹炮", "cylinder", "turret", -2.6, 2.0, 10.2, 1.8, 1.8, 18.0, "DARK").rot(-68, 0, 0));
                d.parts.add(new PartSpec("右榴弹炮", "cylinder", "turret", 2.6, 2.0, 10.2, 1.8, 1.8, 18.0, "DARK").rot(-68, 0, 0));
                d.parts.add(new PartSpec("雷达天线", "aerial", "turret", 4.8, -7.8, 13.2, 0.4, 0.4, 9.0, "EDGE"));
                break;

            case "双足机甲":
                d.parts.add(new PartSpec("左脚掌", "block", "body", -6.5, 0.5, 0, 4.8, 7.5, 2.0, "DARK"));
                d.parts.add(new PartSpec("右脚掌", "block", "body", 6.5, 0.5, 0, 4.8, 7.5, 2.0, "DARK"));
                d.parts.add(new PartSpec("左小腿", "block", "body", -6.5, -0.5, 1.8, 3.2, 3.6, 9.5, "STEEL").rot(12, 0, 0));
                d.parts.add(new PartSpec("右小腿", "block", "body", 6.5, -0.5, 1.8, 3.2, 3.6, 9.5, "STEEL").rot(12, 0, 0));
                d.parts.add(new PartSpec("左大腿", "block", "body", -6.2, 1.0, 10.5, 3.6, 4.2, 7.5, "EDGE").rot(-14, 0, 0));
                d.parts.add(new PartSpec("右大腿", "block", "body", 6.2, 1.0, 10.5, 3.6, 4.2, 7.5, "EDGE").rot(-14, 0, 0));
                d.parts.add(new PartSpec("骨盆转轴", "cylinder", "body", 0, 0, 16.5, 5.4, 5.4, 2.6, "DARK"));
                d.parts.add(new PartSpec("胸甲主体", "block", "turret", 0, 0.5, 19.0, 13.0, 10.5, 8.2, "STEEL").team(0.75));
                d.parts.add(new PartSpec("座舱穹顶", "dome", "turret", 0, 5.6, 22.8, 4.2, 4.2, 3.4, "GLASS").glow(0.2));
                d.parts.add(new PartSpec("左肩甲", "block", "turret", -8.8, 0.5, 21.5, 4.8, 8.5, 5.5, "EDGE").team(0.8));
                d.parts.add(new PartSpec("右肩甲", "block", "turret", 8.8, 0.5, 21.5, 4.8, 8.5, 5.5, "EDGE").team(0.8));
                d.parts.add(new PartSpec("左机炮臂", "cylinder", "turret", -9.2, 3.5, 22.8, 1.8, 1.8, 11.5, "DARK").rot(-90, 0, 0));
                d.parts.add(new PartSpec("右激光臂", "cylinder", "turret", 9.2, 3.5, 22.8, 1.8, 1.8, 11.5, "GOLD").rot(-90, 0, 0));
                d.parts.add(new PartSpec("背部推进器", "chimney", "turret", -3.2, -5.8, 22.0, 1.8, 1.8, 5.0, "DARK"));
                d.parts.add(new PartSpec("背部推进器2", "chimney", "turret", 3.2, -5.8, 22.0, 1.8, 1.8, 5.0, "DARK"));
                break;

            case "武装直升机":
                d.parts.add(new PartSpec("左滑橇", "beam", "body", -5.2, 1.5, 0.6, 0.8, 13.0, 0.8, "DARK"));
                d.parts.add(new PartSpec("右滑橇", "beam", "body", 5.2, 1.5, 0.6, 0.8, 13.0, 0.8, "DARK"));
                d.parts.add(new PartSpec("机身中段", "block", "body", 0, 1.5, 2.8, 6.2, 16.5, 5.2, "STEEL").team(0.65));
                d.parts.add(new PartSpec("串列座舱", "dome", "body", 0, 7.2, 6.0, 3.0, 5.8, 2.8, "GLASS").glow(0.2));
                d.parts.add(new PartSpec("尾梁", "block", "body", 0, -13.5, 5.2, 2.0, 15.0, 2.4, "STEEL").team(0.5));
                d.parts.add(new PartSpec("垂尾", "plate", "body", 0, -20.5, 5.5, 0.8, 4.2, 6.8, "EDGE").team(0.8));
                d.parts.add(new PartSpec("短翼左", "plate", "body", -7.2, 2.2, 4.6, 8.8, 4.2, 1.0, "EDGE").team(0.6));
                d.parts.add(new PartSpec("短翼右", "plate", "body", 7.2, 2.2, 4.6, 8.8, 4.2, 1.0, "EDGE").team(0.6));
                d.parts.add(new PartSpec("火箭巢左", "cylinder", "body", -9.2, 2.6, 3.6, 1.5, 5.8, 5.8, "DARK").rot(-90, 0, 0));
                d.parts.add(new PartSpec("火箭巢右", "cylinder", "body", 9.2, 2.6, 3.6, 1.5, 5.8, 5.8, "DARK").rot(-90, 0, 0));
                d.parts.add(new PartSpec("旋翼毂", "cylinder", "turret", 0, 2.0, 8.0, 1.6, 1.6, 2.6, "DARK"));
                d.parts.add(new PartSpec("主旋翼A", "plate", "turret", 0, 2.0, 10.2, 34.0, 1.4, 0.4, "DARK"));
                d.parts.add(new PartSpec("主旋翼B", "plate", "turret", 0, 2.0, 10.2, 1.4, 34.0, 0.4, "DARK"));
                break;

            case "重型驱逐舰":
                d.parts.add(new PartSpec("下船体", "block", "body", 0, 0, 0, 13.0, 44.0, 4.2, "DARK"));
                d.parts.add(new PartSpec("主甲板", "plate", "body", 0, 0, 4.2, 12.2, 42.0, 1.2, "STEEL").team(0.3));
                d.parts.add(new PartSpec("尖锐舰首", "cone", "body", 0, 21.5, 2.6, 11.5, 11.5, 10.5, "STEEL").rot(-90, 0, 0).team(0.35));
                d.parts.add(new PartSpec("上层建筑", "block", "body", 0, -4.0, 5.4, 8.6, 16.0, 5.8, "EDGE").team(0.6));
                d.parts.add(new PartSpec("舰桥", "block", "body", 0, -1.0, 11.2, 6.4, 6.5, 4.2, "IVORY").team(0.4));
                d.parts.add(new PartSpec("舰桥舷窗", "plate", "body", 0, 2.4, 13.0, 5.6, 0.5, 1.3, "GLASS").glow(0.2));
                d.parts.add(new PartSpec("雷达桅杆", "aerial", "body", 0, -2.5, 15.2, 0.5, 0.5, 11.0, "DARK"));
                d.parts.add(new PartSpec("烟囱", "chimney", "body", 0, -9.0, 11.0, 2.4, 2.4, 6.2, "DARK"));
                d.parts.add(new PartSpec("主炮塔", "block", "turret", 0, 11.0, 5.4, 6.2, 7.0, 3.0, "STEEL").team(0.75));
                d.parts.add(new PartSpec("左主炮", "cylinder", "turret", -1.4, 13.8, 6.9, 1.1, 1.1, 10.0, "DARK").rot(-90, 0, 0));
                d.parts.add(new PartSpec("右主炮", "cylinder", "turret", 1.4, 13.8, 6.9, 1.1, 1.1, 10.0, "DARK").rot(-90, 0, 0));
                break;

            case "自动防御炮台":
                d.parts.add(new PartSpec("混凝土基座", "cylinder", "body", 0, 0, 0, 11.5, 11.5, 2.6, "EDGE"));
                d.parts.add(new PartSpec("装甲围栏", "cylinder", "body", 0, 0, 2.6, 8.8, 8.8, 3.0, "STEEL").team(0.4));
                d.parts.add(new PartSpec("警戒标线", "caution", "body", 0, 0, 2.7, 9.6, 9.6, 0.6, "GOLD"));
                d.parts.add(new PartSpec("旋转炮座", "dome", "turret", 0, 0, 5.6, 7.6, 7.6, 4.6, "STEEL").team(0.8));
                d.parts.add(new PartSpec("光电仪", "optic", "turret", 0, 4.8, 8.2, 2.2, 2.2, 2.0, "HOT").glow(0.75));
                d.parts.add(new PartSpec("左双联炮", "cylinder", "turret", -2.2, 2.2, 7.6, 1.3, 1.3, 11.0, "DARK").rot(-90, 0, 0));
                d.parts.add(new PartSpec("右双联炮", "cylinder", "turret", 2.2, 2.2, 7.6, 1.3, 1.3, 11.0, "DARK").rot(-90, 0, 0));
                break;

            default:
                // 空模板：保留原版模型，供用户自行叠加新部件
                d.replaceBase = false;
                break;
        }
        return d;
    }

    // =========================================================================
    // 格式化辅助方法与极简零依赖 JSON 解析器
    // =========================================================================

    /** 将浮点数格式化为简洁 JSON 数值（整数省略小数点，最多保留 4 位小数）。 */
    private static String fmt(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "0";
        double r = Math.rint(v * 10000.0) / 10000.0;
        if (r == (long) r) return Long.toString((long) r);
        return Double.toString(r);
    }

    /** 将普通字符串转义并包裹为合法 JSON 字符串字面量。 */
    private static String jsonStr(String s) {
        if (s == null) return "\"\"";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"':  sb.append("\\\""); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 32) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    /** 安全读取 JSON 字符串字段，类型不符时返回默认值。 */
    private static String str(Object o, String def) {
        return o instanceof String ? (String) o : def;
    }

    /** 安全读取 JSON 数值字段，类型不符时返回默认值。 */
    private static double num(Object o, double def) {
        return o instanceof Number ? ((Number) o).doubleValue() : def;
    }

    /** 安全读取 JSON 布尔字段，类型不符时返回默认值。 */
    private static boolean bool(Object o, boolean def) {
        return o instanceof Boolean ? (Boolean) o : def;
    }

    /**
     * 轻量级递归下降 JSON 解析器，避免向游戏 {@code custom_classes/} 引入任何额外 JSON 库。
     */
    private static final class JsonParser {
        /** 完整 JSON 输入文本。 */
        private final String s;
        /** 当前扫描字符下标。 */
        private int pos;

        JsonParser(String s) {
            this.s = s;
        }

        /** 解析根节点值。 */
        Object parse() {
            skipWs();
            return readValue();
        }

        /** 跳过空白字符（空格、制表符、换行等）。 */
        private void skipWs() {
            while (pos < s.length() && s.charAt(pos) <= ' ') pos++;
        }

        /** 根据首字符分派读取对象、数组、字符串、布尔、空值或数值。 */
        private Object readValue() {
            skipWs();
            if (pos >= s.length()) throw new IllegalArgumentException("JSON 意外结束");
            char c = s.charAt(pos);
            if (c == '{') return readObject();
            if (c == '[') return readArray();
            if (c == '"') return readString();
            if (c == 't') { pos += 4; return Boolean.TRUE; }
            if (c == 'f') { pos += 5; return Boolean.FALSE; }
            if (c == 'n') { pos += 4; return null; }
            return readNumber();
        }

        /** 解析 JSON 对象 {@code {...}} 并保持字段顺序。 */
        private Map<String, Object> readObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++; // 跳过 '{'
            skipWs();
            if (pos < s.length() && s.charAt(pos) == '}') { pos++; return map; }
            while (pos < s.length()) {
                skipWs();
                String key = readString();
                skipWs();
                if (pos >= s.length() || s.charAt(pos) != ':') {
                    throw new IllegalArgumentException("缺少 ':'，位置: " + pos);
                }
                pos++;
                Object val = readValue();
                map.put(key, val);
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ',') { pos++; continue; }
                if (pos < s.length() && s.charAt(pos) == '}') { pos++; return map; }
                throw new IllegalArgumentException("缺少 ',' 或 '}'，位置: " + pos);
            }
            throw new IllegalArgumentException("JSON 对象未正常闭合");
        }

        /** 解析 JSON 数组 {@code [...]}。 */
        private List<Object> readArray() {
            List<Object> list = new ArrayList<>();
            pos++; // 跳过 '['
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ']') { pos++; return list; }
            while (pos < s.length()) {
                list.add(readValue());
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ',') { pos++; continue; }
                if (pos < s.length() && s.charAt(pos) == ']') { pos++; return list; }
                throw new IllegalArgumentException("缺少 ',' 或 ']'，位置: " + pos);
            }
            throw new IllegalArgumentException("JSON 数组未正常闭合");
        }

        /** 解析 JSON 字符串并还原转义序列。 */
        private String readString() {
            if (s.charAt(pos) != '"') throw new IllegalArgumentException("期望 '\"'，位置: " + pos);
            pos++;
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    char e = s.charAt(pos++);
                    switch (e) {
                        case '"':  sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/':  sb.append('/'); break;
                        case 'n':  sb.append('\n'); break;
                        case 'r':  sb.append('\r'); break;
                        case 't':  sb.append('\t'); break;
                        case 'b':  sb.append('\b'); break;
                        case 'f':  sb.append('\f'); break;
                        case 'u':
                            String hex = s.substring(pos, pos + 4);
                            pos += 4;
                            sb.append((char) Integer.parseInt(hex, 16));
                            break;
                        default: sb.append(e);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("JSON 字符串未正常闭合");
        }

        /** 解析整数、小数及科学计数法数值。 */
        private Number readNumber() {
            int start = pos;
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') pos++;
                else break;
            }
            return Double.parseDouble(s.substring(start, pos));
        }
    }
}
