import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 纯 Java 零依赖 Wavefront {@code .obj} 三维网格导入与导出工具。
 *
 * <p>导入时支持负索引、多边形扇形三角化、缺失法线自动计算以及可选的 Y-up → Z-up 坐标转换；
 * 导出时支持将 {@link ModelStudioSpec.CustomModelDef} 导出为 Blender 或 RWX 可直接加载的 OBJ 文件。</p>
 */
public final class ObjMeshLoader {

    /** 禁止实例化工具类。 */
    private ObjMeshLoader() {}

    /**
     * 解码后的三角形网格数据容器（非索引展开格式，便于直接提交至 {@code CompositeMesh}）。
     */
    public static final class Mesh {
        /** 展平后的顶点坐标数组（长度 = triCount × 9）。 */
        public final float[] positions;
        /** 展平后的顶点法线数组（长度 = triCount × 9）。 */
        public final float[] normals;
        /** 三角面片总数。 */
        public final int triCount;

        /**
         * 构造网格数据对象。
         *
         * @param positions 顶点坐标数组
         * @param normals   法线向量数组
         */
        public Mesh(float[] positions, float[] normals) {
            this.positions = positions;
            this.normals = normals;
            this.triCount = positions.length / 9;
        }
    }

    /**
     * 读取并解析 Wavefront {@code .obj} 文件。
     *
     * @param file      OBJ 文件路径
     * @param yUpToZUp  是否将 Blender 常见的 Y-up 坐标系转换为 RW3D 的 Z-up 坐标系
     * @return 解析后的三角形网格
     * @throws IOException 读取文件失败时抛出
     */
    public static Mesh loadObj(Path file, boolean yUpToZUp) throws IOException {
        List<float[]> verts = new ArrayList<>();
        List<float[]> norms = new ArrayList<>();
        List<Float> outPos = new ArrayList<>();
        List<Float> outNorm = new ArrayList<>();

        for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] tok = line.split("\\s+");
            if ("v".equals(tok[0]) && tok.length >= 4) {
                float x = Float.parseFloat(tok[1]);
                float y = Float.parseFloat(tok[2]);
                float z = Float.parseFloat(tok[3]);
                if (yUpToZUp) {
                    // Blender Y-up -> RW3D Z-up：(x, y, z) -> (x, -z, y)
                    verts.add(new float[]{ x, -z, y });
                } else {
                    verts.add(new float[]{ x, y, z });
                }
            } else if ("vn".equals(tok[0]) && tok.length >= 4) {
                float x = Float.parseFloat(tok[1]);
                float y = Float.parseFloat(tok[2]);
                float z = Float.parseFloat(tok[3]);
                if (yUpToZUp) {
                    norms.add(new float[]{ x, -z, y });
                } else {
                    norms.add(new float[]{ x, y, z });
                }
            } else if ("f".equals(tok[0]) && tok.length >= 4) {
                // 解析面片顶点索引与法线索引，并对四边形/多边形执行扇形三角化
                int n = tok.length - 1;
                int[] vi = new int[n];
                int[] ni = new int[n];
                for (int i = 0; i < n; i++) {
                    String[] parts = tok[i + 1].split("/");
                    vi[i] = resolveIndex(Integer.parseInt(parts[0]), verts.size());
                    ni[i] = (parts.length >= 3 && !parts[2].isEmpty())
                        ? resolveIndex(Integer.parseInt(parts[2]), norms.size())
                        : -1;
                }
                for (int i = 1; i + 1 < n; i++) {
                    float[] a = verts.get(vi[0]);
                    float[] b = verts.get(vi[i]);
                    float[] c = verts.get(vi[i + 1]);
                    // 任一顶点缺少法线时，基于叉乘自动生成面法线
                    float[] fn = null;
                    if (ni[0] < 0 || ni[i] < 0 || ni[i + 1] < 0) {
                        fn = faceNormal(a, b, c);
                    }
                    pushVertex(outPos, outNorm, a, ni[0] >= 0 ? norms.get(ni[0]) : fn);
                    pushVertex(outPos, outNorm, b, ni[i] >= 0 ? norms.get(ni[i]) : fn);
                    pushVertex(outPos, outNorm, c, ni[i + 1] >= 0 ? norms.get(ni[i + 1]) : fn);
                }
            }
        }
        return new Mesh(toArray(outPos), toArray(outNorm));
    }

    /** 将 OBJ 的 1 起始索引（支持负数倒序索引）转换为 0 起始数组下标。 */
    private static int resolveIndex(int raw, int size) {
        return raw > 0 ? raw - 1 : size + raw;
    }

    /** 通过三角形两条边向量叉乘计算归一化面法线。 */
    private static float[] faceNormal(float[] a, float[] b, float[] c) {
        float ux = b[0] - a[0], uy = b[1] - a[1], uz = b[2] - a[2];
        float vx = c[0] - a[0], vy = c[1] - a[1], vz = c[2] - a[2];
        float nx = uy * vz - uz * vy;
        float ny = uz * vx - ux * vz;
        float nz = ux * vy - uy * vx;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1e-6f) return new float[]{ 0, 0, 1 };
        return new float[]{ nx / len, ny / len, nz / len };
    }

    /** 将单个顶点的位置和法线追加至输出集合。 */
    private static void pushVertex(List<Float> p, List<Float> n, float[] v, float[] nv) {
        p.add(v[0]); p.add(v[1]); p.add(v[2]);
        n.add(nv[0]); n.add(nv[1]); n.add(nv[2]);
    }

    /** 将 {@code List<Float>} 转换为原始 {@code float[]} 数组。 */
    private static float[] toArray(List<Float> list) {
        float[] a = new float[list.size()];
        for (int i = 0; i < list.size(); i++) a[i] = list.get(i);
        return a;
    }

    /**
     * 将自定义模型定义导出为 Wavefront {@code .obj} 文件（便于导入 Blender 或 RWX）。
     *
     * @param def        自定义模型定义
     * @param objBaseDir 相对 OBJ 文件的解析基准目录
     * @param outFile    导出目标文件路径
     * @param zUpToYUp   是否将 RW3D Z-up 坐标系转换为 Blender/RWX 常用的 Y-up 坐标系
     * @throws IOException 写入文件失败时抛出
     */
    public static void exportObj(ModelStudioSpec.CustomModelDef def, Path objBaseDir, Path outFile, boolean zUpToYUp) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("# 由 RW3D-ModelStudio 导出\n");
        sb.append("# 单位 ID: ").append(def.unitId).append("\n\n");
        List<double[]> vList = new ArrayList<>();
        List<int[]> fList = new ArrayList<>();

        for (ModelStudioSpec.PartSpec p : def.parts) {
            if (!p.enabled) continue;
            sb.append("o ").append(p.name.replaceAll("\\s+", "_")).append('\n');
            int base = vList.size();
            if ("obj".equals(p.type) && p.objFile != null && !p.objFile.isEmpty()) {
                // 嵌套引用的外部 OBJ 部件直接读取并应用当前部件/整体变换
                Path src = Path.of(p.objFile);
                if (!src.isAbsolute() && objBaseDir != null) src = objBaseDir.resolve(p.objFile);
                if (Files.isRegularFile(src)) {
                    Mesh m = loadObj(src, false);
                    for (int t = 0; t < m.triCount; t++) {
                        int i0 = vList.size() + 1;
                        for (int k = 0; k < 3; k++) {
                            int o = (t * 3 + k) * 3;
                            vList.add(transform(p, def, m.positions[o], m.positions[o + 1], m.positions[o + 2], zUpToYUp));
                        }
                        fList.add(new int[]{ i0, i0 + 1, i0 + 2 });
                    }
                }
            } else if ("cylinder".equals(p.type) || "cone".equals(p.type) || "dome".equals(p.type)
                || "aerial".equals(p.type) || "chimney".equals(p.type) || "optic".equals(p.type)) {
                // 旋转体类部件近似导出为 12 棱柱/棱锥网格
                double r = Math.max(0.15, p.w * 0.5);
                double topR = "cone".equals(p.type) ? 0.0 : ("dome".equals(p.type) ? r * 0.25 : r);
                double h = Math.max(0.2, p.h);
                int seg = 12;
                int botStart = base + 1;
                for (int i = 0; i < seg; i++) {
                    double ang = 2.0 * Math.PI * i / seg;
                    vList.add(transform(p, def, Math.cos(ang) * r, Math.sin(ang) * r, 0, zUpToYUp));
                }
                int topStart = vList.size() + 1;
                for (int i = 0; i < seg; i++) {
                    double ang = 2.0 * Math.PI * i / seg;
                    vList.add(transform(p, def, Math.cos(ang) * topR, Math.sin(ang) * topR, h, zUpToYUp));
                }
                int botCenter = vList.size() + 1;
                vList.add(transform(p, def, 0, 0, 0, zUpToYUp));
                int topCenter = vList.size() + 1;
                vList.add(transform(p, def, 0, 0, h, zUpToYUp));
                for (int i = 0; i < seg; i++) {
                    int ni = (i + 1) % seg;
                    fList.add(new int[]{ botStart + i, botStart + ni, topStart + ni });
                    fList.add(new int[]{ botStart + i, topStart + ni, topStart + i });
                    fList.add(new int[]{ botCenter, botStart + ni, botStart + i });
                    fList.add(new int[]{ topCenter, topStart + i, topStart + ni });
                }
            } else {
                // 其余块状原语（block/plate/slab/hatch/grille 等）导出为六面体包围盒
                double hx = Math.max(0.1, p.w * 0.5);
                double hy = Math.max(0.1, p.l * 0.5);
                double hz = Math.max(0.1, p.h);
                double[][] corners = {
                    { -hx, -hy, 0 }, { hx, -hy, 0 }, { hx, hy, 0 }, { -hx, hy, 0 },
                    { -hx, -hy, hz }, { hx, -hy, hz }, { hx, hy, hz }, { -hx, hy, hz }
                };
                for (double[] c : corners) vList.add(transform(p, def, c[0], c[1], c[2], zUpToYUp));
                int[][] quads = {
                    { 0, 3, 2, 1 }, { 4, 5, 6, 7 }, { 0, 1, 5, 4 },
                    { 2, 3, 7, 6 }, { 1, 2, 6, 5 }, { 3, 0, 4, 7 }
                };
                for (int[] q : quads) {
                    fList.add(new int[]{ base + 1 + q[0], base + 1 + q[1], base + 1 + q[2] });
                    fList.add(new int[]{ base + 1 + q[0], base + 1 + q[2], base + 1 + q[3] });
                }
            }
        }

        for (double[] v : vList) {
            sb.append(String.format(java.util.Locale.ROOT, "v %.4f %.4f %.4f\n", v[0], v[1], v[2]));
        }
        sb.append('\n');
        for (int[] f : fList) {
            sb.append("f ").append(f[0]).append(' ').append(f[1]).append(' ').append(f[2]).append('\n');
        }
        if (outFile.getParent() != null) Files.createDirectories(outFile.getParent());
        Files.writeString(outFile, sb.toString(), StandardCharsets.UTF_8);
    }

    /** 对部件局部坐标依次施加部件旋转、平移、整体缩放/偏移/偏航以及可选坐标系转换。 */
    private static double[] transform(ModelStudioSpec.PartSpec p, ModelStudioSpec.CustomModelDef def,
                                      double x, double y, double z, boolean zUpToYUp) {
        double[] v = { x, y, z };
        v = rotX(v, p.rx);
        v = rotY(v, p.ry);
        v = rotZ(v, p.rz);
        v[0] = (v[0] + p.x) * def.scaleX + def.offsetX;
        v[1] = (v[1] + p.y) * def.scaleY + def.offsetY;
        v[2] = (v[2] + p.z) * def.scaleZ + def.offsetZ;
        v = rotZ(v, def.yawOffset);
        if (zUpToYUp) return new double[]{ v[0], v[2], -v[1] };
        return v;
    }

    /** 绕 X 轴旋转给定角度（度）。 */
    private static double[] rotX(double[] v, double deg) {
        if (Math.abs(deg) < 1e-6) return v;
        double r = Math.toRadians(deg), c = Math.cos(r), s = Math.sin(r);
        return new double[]{ v[0], v[1] * c - v[2] * s, v[1] * s + v[2] * c };
    }

    /** 绕 Y 轴旋转给定角度（度）。 */
    private static double[] rotY(double[] v, double deg) {
        if (Math.abs(deg) < 1e-6) return v;
        double r = Math.toRadians(deg), c = Math.cos(r), s = Math.sin(r);
        return new double[]{ v[0] * c + v[2] * s, v[1], -v[0] * s + v[2] * c };
    }

    /** 绕 Z 轴旋转给定角度（度）。 */
    private static double[] rotZ(double[] v, double deg) {
        if (Math.abs(deg) < 1e-6) return v;
        double r = Math.toRadians(deg), c = Math.cos(r), s = Math.sin(r);
        return new double[]{ v[0] * c - v[1] * s, v[0] * s + v[1] * c, v[2] };
    }
}
