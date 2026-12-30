import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

/**
 * 编辑器与游戏本体共用的自定义 3D 模型运行时调度器。
 *
 * <p>同步后此类会被拷贝到 {@code RW3D-1.4.11/custom_classes/} 并与补丁版 {@code Models.class}
 * 协同工作；直接调用 RW3D 原生 {@code CompositeMesh} 显示列表和 {@code hull.frag} 顶点属性，
 * 使自定义/生成部件自动获得 PBR 板缝、铆钉、阴影、做旧与阵营涂装。</p>
 */
public final class CustomModelRuntime {

    /** 游戏运行期存放自定义模型 JSON 与关联 OBJ 的目录（相对于 runtime/）。 */
    private static final Path CUSTOM_DIR = Path.of("custom_models");
    /** 游戏运行期基于文件修改时间（mtime）的热重载缓存。 */
    private static final Map<String, CachedEntry> fileCache = new HashMap<>();
    /** 编辑器内存覆盖表，支持滑块拖动时零磁盘开销实时预览。 */
    private static final Map<String, ModelStudioSpec.CustomModelDef> studioOverrides = new HashMap<>();
    /** 已编译的 OpenGL/CompositeMesh 显示列表缓存。 */
    private static final Map<String, CompiledPair> compiledCache = new HashMap<>();
    /** 外部 OBJ 网格缓存，避免每帧重复解析文件。 */
    private static final Map<String, ObjMeshLoader.Mesh> objCache = new HashMap<>();

    /** 是否处于编辑器预览模式（true=读取内存表，false=读取磁盘 custom_models/）。 */
    public static volatile boolean studioMode = false;
    /** 编辑器中用于预览炮塔挂件旋转效果的实时角度（度）。 */
    public static volatile double studioTurretYaw = 0.0;
    /** 编辑器模式下解析相对 OBJ 路径的基准目录。 */
    public static volatile Path studioObjBaseDir = CUSTOM_DIR;

    /** 是否已完成对原版 {@code Models.assemble$orig} 的方法句柄查找。 */
    private static boolean lookupDone = false;
    /** 指向原始 {@code Models.assemble} 实现的 {@link MethodHandle}。 */
    private static MethodHandle origAssemble = null;

    /** 磁盘 JSON 文件缓存项。 */
    private static final class CachedEntry {
        /** 文件最后修改时间戳（毫秒）。 */
        long mtime;
        /** 反序列化后的模型覆盖定义。 */
        ModelStudioSpec.CustomModelDef def;

        CachedEntry(long mtime, ModelStudioSpec.CustomModelDef def) {
            this.mtime = mtime;
            this.def = def;
        }
    }

    /** 按挂接部位拆分的显示列表对（机身静态部件 + 炮塔旋转部件）。 */
    private static final class CompiledPair {
        /** 机身部件显示列表句柄。 */
        int bodyList;
        /** 炮塔部件显示列表句柄。 */
        int turretList;
        /** 对应的缓存版本号，不一致时触发重建。 */
        int version;
        /** 是否包含有效机身部件。 */
        boolean hasBody;
        /** 是否包含有效炮塔部件。 */
        boolean hasTurret;
    }

    /** 全局递增缓存版本号，任意编辑都会使对应单位重新编译显示列表。 */
    private static int studioVersion = 1;

    /** 禁止实例化工具类。 */
    private CustomModelRuntime() {}

    /**
     * 更新编辑器内存中的单位覆盖定义并标记其缓存失效。
     *
     * @param unitId 单位 ID
     * @param def    新的模型定义（传入 {@code null} 表示清除覆盖）
     */
    public static void setStudioOverride(String unitId, ModelStudioSpec.CustomModelDef def) {
        if (def == null) studioOverrides.remove(unitId);
        else studioOverrides.put(unitId, def);
        invalidateUnit(unitId);
    }

    /** 清空编辑器中全部内存覆盖定义并重置缓存。 */
    public static void clearStudioOverrides() {
        studioOverrides.clear();
        invalidateAll();
    }

    /** 使指定单位的编译缓存失效。 */
    public static void invalidateUnit(String unitId) {
        studioVersion++;
        compiledCache.remove(unitId);
    }

    /** 使全部单位编译缓存及 OBJ 网格缓存失效。 */
    public static void invalidateAll() {
        studioVersion++;
        compiledCache.clear();
        objCache.clear();
    }

    /** 懒加载原版 {@code Models.assemble$orig} 句柄；在未打补丁的编辑器环境中自动回退至 {@code Models.assemble}。 */
    private static void ensureOrigHandle() {
        if (lookupDone) return;
        lookupDone = true;
        MethodType mt = MethodType.methodType(
            void.class,
            Models.Rig.class,
            com.corrodinggames.rts.game.units.am.class,
            double.class,
            double.class,
            boolean.class,
            int.class
        );
        try {
            origAssemble = MethodHandles.lookup().findStatic(Models.class, "assemble$orig", mt);
        } catch (Throwable ignored) {
            // 编辑器直接加载未修改的 Models.class 时回退到原方法名
            try {
                origAssemble = MethodHandles.lookup().findStatic(Models.class, "assemble", mt);
            } catch (Throwable ex) {
                ex.printStackTrace();
            }
        }
    }

    /** 调用原版单位模型组装逻辑。 */
    public static void callOriginal(Models.Rig rig, com.corrodinggames.rts.game.units.am unit,
                                    double yaw, double time, boolean preview, int finish) {
        ensureOrigHandle();
        if (origAssemble == null) return;
        try {
            origAssemble.invokeExact(rig, unit, yaw, time, preview, finish);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    /** 解析当前单位生效的自定义模型定义（运行期支持 mtime 热重载）。 */
    private static ModelStudioSpec.CustomModelDef resolve(String unitId) {
        if (studioMode) {
            return studioOverrides.get(unitId);
        }
        Path p = CUSTOM_DIR.resolve(unitId + ".json");
        if (!Files.isRegularFile(p)) {
            if (fileCache.remove(unitId) != null) invalidateUnit(unitId);
            return null;
        }
        try {
            long mtime = Files.getLastModifiedTime(p).toMillis();
            CachedEntry ce = fileCache.get(unitId);
            if (ce != null && ce.mtime == mtime) return ce.def;
            ModelStudioSpec.CustomModelDef def = ModelStudioSpec.CustomModelDef.load(p);
            fileCache.put(unitId, new CachedEntry(mtime, def));
            invalidateUnit(unitId);
            return def;
        } catch (IOException ex) {
            return null;
        }
    }

    /**
     * 渲染统一入口：由补丁版 {@code Models.assemble(...)} 或 {@link StudioViewport} 调用。
     *
     * @param rig     单位模型骨架 Rig
     * @param unit    游戏单位实体（预览模式下为 {@code null}）
     * @param yaw     单位当前偏航角
     * @param time    动画时间（秒）
     * @param preview 是否处于预览模式
     * @param finish  涂装预设编号
     */
    public static void dispatch(Models.Rig rig, com.corrodinggames.rts.game.units.am unit,
                                double yaw, double time, boolean preview, int finish) {
        if (rig == null) {
            callOriginal(null, unit, yaw, time, preview, finish);
            return;
        }
        ModelStudioSpec.CustomModelDef def = resolve(rig.key);
        if (def == null) {
            callOriginal(rig, unit, yaw, time, preview, finish);
            return;
        }

        Models.cleanUV();
        GL11.glPushMatrix();
        try {
            // 应用整体平移、偏航修正与三轴缩放
            GL11.glTranslated(def.offsetX, def.offsetY, def.offsetZ);
            if (Math.abs(def.yawOffset) > 1e-4) {
                GL11.glRotated(def.yawOffset, 0, 0, 1);
            }
            if (Math.abs(def.scaleX - 1.0) > 1e-4 || Math.abs(def.scaleY - 1.0) > 1e-4 || Math.abs(def.scaleZ - 1.0) > 1e-4) {
                GL11.glScaled(def.scaleX, def.scaleY, def.scaleZ);
            }

            // 叠加模式下先绘制原版 3D 模型
            if (!def.replaceBase) {
                callOriginal(rig, unit, yaw, time, preview, finish);
            }

            // 绘制自定义/参数化生成的 3D 部件
            if (!def.parts.isEmpty()) {
                MotorPool.material(rig, unit, finish);
                CompiledPair pair = getOrCompile(rig.key, def);
                if (pair.hasBody) {
                    CompositeMesh.glCallList(pair.bodyList);
                }
                if (pair.hasTurret) {
                    GL11.glPushMatrix();
                    double tyaw = 0.0;
                    if (preview || unit == null) {
                        tyaw = studioTurretYaw;
                    } else if (unit.cL != null && unit.cL.length > 0 && unit.cL[0] != null) {
                        // 游戏内计算主炮塔相对于车身的偏转角
                        tyaw = (unit.cL[0].a - unit.cg);
                    }
                    if (Math.abs(tyaw) > 1e-4) {
                        GL11.glRotated(tyaw, 0, 0, 1);
                    }
                    CompositeMesh.glCallList(pair.turretList);
                    GL11.glPopMatrix();
                }
            }
        } finally {
            Models.cleanUV();
            GL11.glPopMatrix();
        }
    }

    /** 获取或重新编译指定单位的机身/炮塔显示列表对。 */
    private static CompiledPair getOrCompile(String unitId, ModelStudioSpec.CustomModelDef def) {
        CompiledPair cp = compiledCache.get(unitId);
        if (cp != null && cp.version == studioVersion) return cp;

        if (cp == null) {
            cp = new CompiledPair();
            cp.bodyList = GL11.glGenLists(1);
            cp.turretList = GL11.glGenLists(1);
            compiledCache.put(unitId, cp);
        }
        cp.version = studioVersion;

        boolean hasBody = false, hasTurret = false;
        for (ModelStudioSpec.PartSpec p : def.parts) {
            if (!p.enabled) continue;
            if ("turret".equals(p.attach)) hasTurret = true;
            else hasBody = true;
        }
        cp.hasBody = hasBody;
        cp.hasTurret = hasTurret;

        if (hasBody) {
            CompositeMesh.glNewList(cp.bodyList, GL11.GL_COMPILE);
            try {
                for (ModelStudioSpec.PartSpec p : def.parts) {
                    if (p.enabled && !"turret".equals(p.attach)) emitPart(p);
                }
            } finally {
                CompositeMesh.glEndList();
            }
        }
        if (hasTurret) {
            CompositeMesh.glNewList(cp.turretList, GL11.GL_COMPILE);
            try {
                for (ModelStudioSpec.PartSpec p : def.parts) {
                    if (p.enabled && "turret".equals(p.attach)) emitPart(p);
                }
            } finally {
                CompositeMesh.glEndList();
            }
        }
        return cp;
    }

    /** 将单个 {@link ModelStudioSpec.PartSpec} 发射至当前正在录制的显示列表。 */
    private static void emitPart(ModelStudioSpec.PartSpec p) {
        int rgb = p.resolveRgb();
        CompositeMesh.glPushMatrix();
        try {
            CompositeMesh.glTranslated(p.x, p.y, p.z);
            if (Math.abs(p.rx) > 1e-4) CompositeMesh.glRotated(p.rx, 1, 0, 0);
            if (Math.abs(p.ry) > 1e-4) CompositeMesh.glRotated(p.ry, 0, 1, 0);
            if (Math.abs(p.rz) > 1e-4) CompositeMesh.glRotated(p.rz, 0, 0, 1);

            // 通过纹理单元 0 的 (r, g, b) 向 hull.frag 传递 (阵营权重, 粗糙度, 自发光)
            float r = (float) Math.max(0.0, Math.min(1.0, p.teamWeight));
            float g = (float) Math.max(0.05, Math.min(0.98, p.roughness));
            float b = (float) Math.max(0.0, Math.min(1.0, p.emissive));
            // 玻璃预设至少给出 0.2 自发光通道标记，触发 hull.frag 专用座舱玻璃分支
            if ("GLASS".equals(p.colorPreset) && b < 0.18f) b = 0.2f;

            CompositeMesh.glTexCoord3f(r, g, b);
            Models.color(rgb);

            switch (p.type) {
                case "block":
                    emitSolidWithProps(r, g, b, () -> Models.block(rgb, 0, 0, 0, p.w, p.l, p.h));
                    break;
                case "plate":
                    emitSolidWithProps(r, g, b, () -> Models.plate(rgb, 0, 0, 0, p.w, p.l, p.h));
                    break;
                case "slab":
                    emitSolidWithProps(r, g, b, () -> Chassis.slab(rgb, 0, 0, 0, p.w, p.l, p.h));
                    break;
                case "cylinder":
                    emitSolidWithProps(r, g, b, () -> Models.cylinder(rgb, 0, 0, 0, Math.max(0.1, p.w * 0.5), Math.max(0.1, p.h)));
                    break;
                case "cone":
                    emitSolidWithProps(r, g, b, () -> Models.cone(rgb, 0, 0, 0, Math.max(0.1, p.w * 0.5), Math.max(0.1, p.h), 0.0, 12));
                    break;
                case "dome":
                    emitSolidWithProps(r, g, b, () -> Models.dome(rgb, 0, 0, 0, Math.max(0.1, p.w * 0.5), Math.max(0.1, p.h)));
                    break;
                case "beam":
                    emitSolidWithProps(r, g, b, () -> Models.beam(rgb, 0, -p.l * 0.5, 0, 0, p.l * 0.5, 0, Math.max(0.1, p.w * 0.5)));
                    break;
                case "hatch":
                    Models.hatch(0, 0, 0, Math.max(0.3, p.w * 0.5));
                    break;
                case "grille":
                    // 第 6 个参数为百叶格栅条数（非 RGB 颜色），按长度自动计算并限制在 2~16 条之间
                    int slats = Math.max(2, Math.min(16, (int) Math.round(Math.max(p.w, p.l) * 1.2)));
                    MotorPool.grille(0, 0, 0, p.w, p.l, slats);
                    break;
                case "optic":
                    MotorPool.optic(0, 0, 0, Math.max(0.3, p.w * 0.5));
                    break;
                case "headlight":
                    MotorPool.headlight(0, 0, 0, Math.max(0.2, p.w * 0.5));
                    break;
                case "aerial":
                    Models.aerial(0, 0, 0, Math.max(0.5, p.h));
                    break;
                case "chimney":
                    Models.chimney(0, 0, 0, Math.max(0.2, p.w * 0.5), Math.max(0.4, p.h));
                    break;
                case "caution":
                    Models.caution(0, 0, Math.max(0.2, p.w * 0.5));
                    break;
                case "obj":
                    emitObj(p, rgb, r, g, b);
                    break;
                default:
                    Models.block(rgb, 0, 0, 0, p.w, p.l, p.h);
            }
        } finally {
            CompositeMesh.glPopMatrix();
        }
    }

    /** 同步设置 {@code CompositeMesh} 与固定管线纹理单元 0 材质属性后再绘制几何体。 */
    private static void emitSolidWithProps(float team, float rough, float glow, Runnable draw) {
        CompositeMesh.glTexCoord3f(team, rough, glow);
        GL13.glMultiTexCoord3f(GL13.GL_TEXTURE0, team, rough, glow);
        draw.run();
    }

    /** 加载并绘制外部 Wavefront {@code .obj} 部件网格（带路径级缓存）。 */
    private static void emitObj(ModelStudioSpec.PartSpec p, int rgb, float team, float rough, float glow) {
        if (p.objFile == null || p.objFile.isEmpty()) return;
        Path path = Path.of(p.objFile);
        if (!path.isAbsolute()) {
            Path base = studioMode ? studioObjBaseDir : CUSTOM_DIR;
            path = base.resolve(p.objFile);
        }
        String key = path.toAbsolutePath().normalize().toString();
        ObjMeshLoader.Mesh mesh = objCache.get(key);
        if (mesh == null) {
            if (!Files.isRegularFile(path)) return;
            try {
                mesh = ObjMeshLoader.loadObj(path, false);
                objCache.put(key, mesh);
            } catch (IOException ex) {
                return;
            }
        }
        byte cr = (byte) ((rgb >> 16) & 0xFF);
        byte cg = (byte) ((rgb >> 8) & 0xFF);
        byte cb = (byte) (rgb & 0xFF);
        double sx = p.w > 0 ? p.w / 10.0 : 1.0;
        double sy = p.l > 0 ? p.l / 10.0 : 1.0;
        double sz = p.h > 0 ? p.h / 10.0 : 1.0;

        CompositeMesh.glTexCoord3f(team, rough, glow);
        CompositeMesh.glColor3ub(cr, cg, cb);
        CompositeMesh.glBegin(GL11.GL_TRIANGLES);
        for (int i = 0; i < mesh.positions.length; i += 3) {
            CompositeMesh.glNormal3f(mesh.normals[i], mesh.normals[i + 1], mesh.normals[i + 2]);
            CompositeMesh.glVertex3d(mesh.positions[i] * sx, mesh.positions[i + 1] * sy, mesh.positions[i + 2] * sz);
        }
        CompositeMesh.glEnd();
    }
}
