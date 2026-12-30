import java.awt.Color;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import javax.swing.Timer;
import org.lwjgl.BufferUtils;
import org.lwjgl.LWJGLException;
import org.lwjgl.opengl.AWTGLCanvas;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.PixelFormat;

/**
 * 基于 LWJGL 2 {@link AWTGLCanvas} 的实时 3D 模型预览视口。
 *
 * <p>直接复用 RW3D-1.4.11 的 {@code Models}、{@code Chassis}、{@code MotorPool}、
 * {@code Outpost}、{@code Lighting} 与 {@code materials/hull.frag} 着色器管线，
 * 并在 Swing EDT 线程中以单线程安全方式驱动约 60 FPS 刷新与离屏截图导出。</p>
 */
public final class StudioViewport extends AWTGLCanvas {

    /** 当前预览的单位 ID。 */
    public String currentUnitId = "tank";
    /** 当前预览的单位分类类型（如 tank、ship、spider、hq 等）。 */
    public String currentKind = "tank";
    /** 当前是否为 UEE {@code Outpost} 建筑模型。 */
    public boolean isOutpost = false;
    /** 当前阵营涂装 RGB 颜色值。 */
    public int teamRgb = 0x4E8CD9;
    /** 涂装预设索引：0=默认涂装，1=钢灰，2=沙漠，3=冷蓝。 */
    public int finishPreset = 0;
    /** 是否开启线框模式。 */
    public boolean wireframe = false;
    /** 是否预览击毁残骸状态。 */
    public boolean wrecked = false;
    /** 是否显示 {@code hull.frag} 内置的混凝土/钢板转台底座。 */
    public boolean showPlatform = true;
    /** 是否显示 XYZ 三轴坐标指示线。 */
    public boolean showAxes = true;
    /** 是否在无拖拽时自动缓慢旋转展示模型。 */
    public boolean autoSpin = true;
    /** 是否使用透视投影（false 为正交投影）。 */
    public boolean perspective = true;
    /** 能量护盾菲涅尔覆膜强度（0.0~1.0）。 */
    public float shieldCoat = 0.0f;
    /** 细节层次 LOD 等级：0=Full，1=Medium，2=Far。 */
    public int lodLevel = 0;

    /** 相机水平环绕偏航角（度）。 */
    public double camYaw = -128.0;
    /** 相机垂直俯仰角（度，限制在 5°~89°）。 */
    public double camPitch = 52.0;
    /** 相机视距/视野跨度（世界单位）。 */
    public double camSpan = 64.0;
    /** 相机平移偏移 X/Y/Z。 */
    public double panX = 0.0;
    public double panY = 0.0;
    public double panZ = 0.0;

    /** OpenGL 与 RW3D 着色器是否已完成初始化。 */
    private boolean glReady = false;
    /** 初始化阶段的异常信息（成功时为 null）。 */
    private String glError = null;
    /** 启动时间戳（纳秒），用于驱动建筑风扇与动态动画。 */
    private final long startNanos = System.nanoTime();
    /** 帧率统计计数器与窗口时间。 */
    private int fpsCounter = 0;
    private long fpsTime = System.currentTimeMillis();
    /** 当前实时渲染帧率（FPS）。 */
    public int currentFps = 0;
    /** 状态栏展示的最近一次渲染说明。 */
    public String lastRenderNote = "就绪";

    /** 当前按下的鼠标键编号（-1 表示未拖拽）。 */
    private int dragButton = -1;
    /** 上一帧鼠标位置，用于计算拖拽增量。 */
    private int lastMouseX, lastMouseY;
    /** Swing 定时器：在 EDT 上以 ~16ms 间隔请求重绘。 */
    private final Timer timer;
    /** 视角变化回调，用于即时更新底部状态栏。 */
    private Runnable onCameraChanged;

    /**
     * 构造 3D 视口并注册鼠标交互与定时刷新器。
     *
     * @throws LWJGLException OpenGL 像素格式初始化失败时抛出
     */
    public StudioViewport() throws LWJGLException {
        super(new PixelFormat(8, 24, 0, 0));
        setBackground(new Color(24, 30, 39));
        installMouseHandlers();
        timer = new Timer(16, e -> {
            if (isDisplayable() && isShowing()) {
                if (autoSpin && dragButton < 0) {
                    camYaw = wrapDeg(camYaw + 0.35);
                }
                repaint();
            }
        });
    }

    /** 设置视角变更回调。 */
    public void setOnCameraChanged(Runnable r) {
        this.onCameraChanged = r;
    }

    /** 启动实时渲染循环。 */
    public void startLoop() {
        if (!timer.isRunning()) timer.start();
    }

    /** 停止实时渲染循环。 */
    public void stopLoop() {
        if (timer.isRunning()) timer.stop();
    }

    /**
     * 根据单位类型与尺寸自动重置到合适的观察视角与距离。
     *
     * @param unitId  单位 ID
     * @param kind    单位分类
     * @param outpost 是否为 UEE Outpost 建筑
     */
    public void resetCameraForUnit(String unitId, String kind, boolean outpost) {
        this.isOutpost = outpost;
        double span = 64.0;
        if (outpost) {
            span = unitId.contains("capital") || unitId.contains("shipyard") ? 180.0 : 105.0;
            camYaw = -40.0;
            camPitch = 50.0;
        } else if ("ship".equals(kind) || "sub".equals(kind)) {
            span = unitId.contains("heavy") || unitId.contains("battle") || unitId.contains("carrier") ? 140.0 : 95.0;
            camYaw = -115.0;
            camPitch = 54.0;
        } else if ("hq".equals(kind) || "factory".equals(kind) || "silo".equals(kind) || "repair".equals(kind)) {
            span = 115.0;
            camYaw = -35.0;
            camPitch = 52.0;
        } else if (unitId.contains("experimental") || unitId.contains("modularspider") || unitId.contains("mammoth")) {
            span = 110.0;
            camYaw = -128.0;
            camPitch = 52.0;
        } else {
            camYaw = -128.0;
            camPitch = 52.0;
        }
        camSpan = span;
        panX = 0.0;
        panY = 0.0;
        panZ = 0.0;
    }

    /**
     * 热重载指定单位的原版 {@code Models$Rig} 缓存（修改 {@code models.txt} 参数后立即生效）。
     *
     * @param unitId 单位 ID
     * @param entry  最新配置条目
     */
    public void reloadRig(String unitId, ModelStudioSpec.ModelsTxtEntry entry) {
        if (entry != null) {
            Models.catalog.put(unitId, entry.toCatalogArray());
        }
        Models.rigs.remove(unitId);
        Models.errors.remove(unitId);
        CustomModelRuntime.invalidateUnit(unitId);
    }

    /** 返回 OpenGL 与着色器是否初始化就绪。 */
    public boolean isGlReady() {
        return glReady;
    }

    /** 返回 OpenGL 初始化错误信息（无错误时为 null）。 */
    public String getGlError() {
        return glError;
    }

    @Override
    protected void initGL() {
        try {
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            GL11.glDisable(GL11.GL_CULL_FACE);
            // 调用 RW3D 原生 Lighting 初始化，编译 materials/*.glsl 着色器并上传噪声底图
            Lighting.init();
            glReady = true;
            lastRenderNote = Lighting.available ? "RW3D hull.frag 着色器已就绪" : "回退至基础 OpenGL";
        } catch (Throwable t) {
            glError = t.toString();
            lastRenderNote = "GL 初始化错误: " + t.getMessage();
            t.printStackTrace();
        }
    }

    @Override
    protected void paintGL() {
        int w = Math.max(1, getWidth());
        int h = Math.max(1, getHeight());
        renderScene(w, h, false);
        try {
            swapBuffers();
        } catch (LWJGLException e) {
            e.printStackTrace();
        }
        // 每 500ms 刷新一次 FPS 统计值
        long now = System.currentTimeMillis();
        fpsCounter++;
        if (now - fpsTime >= 500) {
            currentFps = (int) Math.round(fpsCounter * 1000.0 / (now - fpsTime));
            fpsCounter = 0;
            fpsTime = now;
        }
    }

    /**
     * 执行完整单帧 3D 渲染流程：清屏 → 投影/相机矩阵 → hull.frag 统一参数 → 转台 → 单位 → 坐标轴。
     *
     * @param w             视口宽度（像素）
     * @param h             视口高度（像素）
     * @param transparentBg 是否使用全透明背景（导出 PNG 头像时启用）
     */
    private void renderScene(int w, int h, boolean transparentBg) {
        GL11.glViewport(0, 0, w, h);
        if (transparentBg) {
            GL11.glClearColor(0f, 0f, 0f, 0f);
        } else {
            GL11.glClearColor(0.095f, 0.12f, 0.16f, 1.0f);
        }
        GL11.glClearDepth(1.0);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LEQUAL);
        GL11.glDepthMask(true);
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_CULL_FACE);

        double yawRad = Math.toRadians(camYaw);
        double pitchRad = Math.toRadians(camPitch);
        double aspect = (double) w / (double) h;
        double span = Math.max(8.0, camSpan);

        // 配置投影与观察矩阵（RW3D 使用 Z-up 右手坐标系）
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        GL11.glLoadIdentity();
        if (perspective) {
            double fovY = 38.0;
            double dist = (span * 0.52) / Math.tan(Math.toRadians(fovY * 0.5));
            double near = Math.max(0.5, dist * 0.02);
            double far = Math.max(3200.0, dist * 20.0);
            double top = near * Math.tan(Math.toRadians(fovY * 0.5));
            double right = top * aspect;
            GL11.glFrustum(-right, right, -top, top, near, far);
            GL11.glTranslated(panX, panY - span * 0.04, -dist);
        } else {
            double halfH = span * 0.52;
            double halfW = halfH * aspect;
            GL11.glOrtho(-halfW, halfW, -halfH, halfH, -3200.0, 3200.0);
            GL11.glTranslated(panX, panY - span * 0.04, 0.0);
        }
        GL11.glRotated(-camPitch, 1.0, 0.0, 0.0);
        GL11.glRotated(camYaw, 0.0, 0.0, 1.0);
        GL11.glTranslated(0, 0, -panZ);

        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glLoadIdentity();

        // 计算单位视线方向向量，供 hull.frag 菲涅尔、玻璃高光与清漆反射使用
        double eyeX = Math.sin(pitchRad) * Math.sin(yawRad);
        double eyeY = Math.sin(pitchRad) * Math.cos(yawRad);
        double eyeZ = Math.cos(pitchRad);

        boolean useHull = Lighting.available && Lighting.hull != 0;
        if (useHull) {
            Lighting.start(Lighting.hull, null);
            int prog = Lighting.hull;
            Lighting.team(teamRgb);
            Lighting.wreck(wrecked);
            Lighting.coat(shieldCoat, 0.0f);
            GL20.glUniform4f(Lighting.loc(prog, "eye"), (float) eyeX, (float) eyeY, (float) eyeZ, 0f);
            GL20.glUniform1f(Lighting.loc(prog, "stepUV"), 0f);
            GL20.glUniform1f(Lighting.loc(prog, "finish"), (float) finishPreset);
            GL20.glUniform1f(Lighting.loc(prog, "wire"), wireframe ? 1f : 0f);
            GL20.glUniform1f(Lighting.loc(prog, "apron"), 0f);
            GL20.glUniform1f(Lighting.loc(prog, "previewSize"), (float) Math.max(span * 0.92, 32.0));
            GL13.glMultiTexCoord3f(GL13.GL_TEXTURE1, 0f, 0f, 0f);
        }

        CompositeMesh.level = lodLevel;
        Mechanics.distant = (lodLevel >= 2);
        double time = (System.nanoTime() - startNanos) * 1e-9;

        // 绘制内置转台底座（透明导出模式下跳过）
        if (showPlatform && !transparentBg) {
            drawPlatform(span * 0.48, useHull);
        }

        // 绘制当前选中单位或 UEE Outpost 建筑
        GL11.glPushMatrix();
        try {
            if (isOutpost) {
                boolean drawn = Outpost.site(currentUnitId, null, time);
                lastRenderNote = drawn ? "UEE 建筑 · Outpost" : "Outpost 未匹配: " + currentUnitId;
            } else {
                String kind = (currentKind == null || currentKind.isEmpty())
                    ? Models.classify(null, currentUnitId)
                    : currentKind;
                Models.Rig rig = Models.get(currentUnitId, kind);
                if (rig != null) {
                    CustomModelRuntime.dispatch(rig, null, 0.0, time, true, finishPreset);
                    lastRenderNote = (rig.local != null ? "Mod专属建模 · " : "原版程序化建模 · ") + kind;
                } else {
                    lastRenderNote = "模型未在 models.txt 中找到 (" + currentUnitId + ")";
                }
            }
        } catch (Throwable t) {
            lastRenderNote = "渲染异常: " + t.getClass().getSimpleName() + " " + t.getMessage();
        } finally {
            GL11.glPopMatrix();
        }

        if (useHull) {
            GL20.glUniform1f(Lighting.loc(Lighting.hull, "previewSize"), 0f);
            GL20.glUniform1f(Lighting.loc(Lighting.hull, "wire"), 0f);
            Lighting.stop();
        }

        // 绘制可选 XYZ 坐标轴辅助线（X=红，Y=绿，Z=蓝）
        if (showAxes && !transparentBg) {
            drawAxes(span * 0.36);
        }
        GL11.glFlush();
    }

    /** 利用 {@code hull.frag} 内置 {@code platform()} 分支（props.b &lt; -0.5）绘制工业圆盘转台。 */
    private void drawPlatform(double halfSize, boolean useHull) {
        GL11.glPushMatrix();
        GL11.glBegin(GL11.GL_QUADS);
        if (useHull) {
            GL11.glTexCoord3f(0f, 0f, -1f);
        } else {
            GL11.glColor3f(0.18f, 0.22f, 0.26f);
        }
        GL11.glNormal3f(0f, 0f, 1f);
        GL11.glVertex3d(-halfSize, -halfSize, -0.15);
        GL11.glVertex3d(halfSize, -halfSize, -0.15);
        GL11.glVertex3d(halfSize, halfSize, -0.15);
        GL11.glVertex3d(-halfSize, halfSize, -0.15);
        GL11.glEnd();
        GL11.glPopMatrix();
    }

    /** 绘制世界原点处的 XYZ 坐标参考线。 */
    private void drawAxes(double len) {
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glLineWidth(1.6f);
        GL11.glBegin(GL11.GL_LINES);
        // X 轴（红色）
        GL11.glColor3f(0.95f, 0.32f, 0.32f);
        GL11.glVertex3d(0, 0, 0.05); GL11.glVertex3d(len, 0, 0.05);
        // Y 轴 / 车头正方向（绿色）
        GL11.glColor3f(0.32f, 0.90f, 0.45f);
        GL11.glVertex3d(0, 0, 0.05); GL11.glVertex3d(0, len, 0.05);
        // Z 轴 / 高度方向（蓝色）
        GL11.glColor3f(0.35f, 0.65f, 0.98f);
        GL11.glVertex3d(0, 0, 0.05); GL11.glVertex3d(0, 0, len * 0.75);
        GL11.glEnd();
        GL11.glLineWidth(1.0f);
    }

    /**
     * 同步截取当前 3D 视口并保存为 PNG 图片。
     * 调用 {@code glFinish()} 与 {@code glReadBuffer(GL_BACK)} 确保核显（如 Intel UHD）回读的是最新帧。
     *
     * @param outFile       目标 PNG 文件路径
     * @param transparentBg 是否导出透明背景
     * @throws IOException    写入图片失败时抛出
     * @throws LWJGLException 切换 OpenGL 上下文失败时抛出
     */
    public void capturePng(Path outFile, boolean transparentBg) throws IOException, LWJGLException {
        int w = Math.max(1, getWidth());
        int h = Math.max(1, getHeight());
        ByteBuffer buf = BufferUtils.createByteBuffer(w * h * 4);
        // 截图完成后立即释放 EDT 上的 OpenGL 上下文，避免后续 AWTGLCanvas.removeNotify()/dispose() 死锁
        try {
            makeCurrent();
            renderScene(w, h, transparentBg);
            GL11.glFinish();
            GL11.glReadBuffer(GL11.GL_BACK);
            GL11.glReadPixels(0, 0, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
            // 若为透明背景截图，重新绘制正常画面恢复视口显示
            if (transparentBg) {
                renderScene(w, h, false);
                swapBuffers();
            }
        } finally {
            try { releaseContext(); } catch (Exception ignored) {}
        }
        // OpenGL 帧缓冲原点在左下角，转换为 BufferedImage 左上角原点
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = ((h - 1 - y) * w + x) * 4;
                int r = buf.get(i) & 0xFF;
                int g = buf.get(i + 1) & 0xFF;
                int b = buf.get(i + 2) & 0xFF;
                int a = buf.get(i + 3) & 0xFF;
                img.setRGB(x, y, (a << 24) | (r << 16) | (g << 8) | b);
            }
        }
        ImageIO.write(img, "PNG", outFile.toFile());
    }

    /** 安装鼠标拖拽旋转、右键/中键平移、滚轮缩放与双击重置交互监听。 */
    private void installMouseHandlers() {
        MouseAdapter ma = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                dragButton = e.getButton();
                lastMouseX = e.getX();
                lastMouseY = e.getY();
                requestFocusInWindow();
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                dragButton = -1;
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) {
                    resetCameraForUnit(currentUnitId, currentKind, isOutpost);
                    if (onCameraChanged != null) onCameraChanged.run();
                }
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                int dx = e.getX() - lastMouseX;
                int dy = e.getY() - lastMouseY;
                lastMouseX = e.getX();
                lastMouseY = e.getY();
                if (dragButton == MouseEvent.BUTTON1) {
                    camYaw = wrapDeg(camYaw + dx * 0.55);
                    camPitch = Math.max(5.0, Math.min(89.0, camPitch + dy * 0.45));
                } else if (dragButton == MouseEvent.BUTTON3 || dragButton == MouseEvent.BUTTON2) {
                    double s = camSpan / Math.max(200.0, getHeight());
                    panX += dx * s;
                    panY -= dy * s;
                }
                if (onCameraChanged != null) onCameraChanged.run();
                repaint();
            }

            @Override
            public void mouseWheelMoved(MouseWheelEvent e) {
                double factor = e.getWheelRotation() > 0 ? 1.12 : 0.89;
                camSpan = Math.max(10.0, Math.min(480.0, camSpan * factor));
                if (onCameraChanged != null) onCameraChanged.run();
                repaint();
            }
        };
        addMouseListener(ma);
        addMouseMotionListener(ma);
        addMouseWheelListener(ma);
    }

    /** 将角度归一化至 [-180°, 180°] 区间。 */
    private static double wrapDeg(double d) {
        while (d > 180.0) d -= 360.0;
        while (d < -180.0) d += 360.0;
        return d;
    }
}
