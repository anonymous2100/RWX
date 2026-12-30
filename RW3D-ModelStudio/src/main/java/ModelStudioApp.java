import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.FlatDarculaLaf;
import com.formdev.flatlaf.FlatDarkLaf;
import com.formdev.flatlaf.FlatIntelliJLaf;
import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.themes.FlatMacDarkLaf;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;

/**
 * RW3D-1.4.11 桌面端单位模型预览、微调、生成与同步工具（Model Studio）。
 *
 * <p>基于 Java Swing + <b>FlatLaf</b> 现代主题框架 + LWJGL 2 {@link StudioViewport} 构建，
 * 期望启动工作目录为 {@code RW3D-1.4.11/runtime}。</p>
 */
public final class ModelStudioApp extends JFrame {

    /** 顶部工具栏快捷切换的 8 种标准阵营涂装色。 */
    private static final int[] TEAM_COLORS = {
        0x4E8CD9, 0xD94E4E, 0x45B36E, 0xE6C23A,
        0x9B6CE2, 0xE07A33, 0x38B2AC, 0x8F9AA8
    };

    /** RW3D-1.4.11 新增的 11 类 UEE {@code Outpost} 建筑 ID。 */
    private static final String[] OUTPOST_IDS = {
        "sc_hq", "sc_center", "sc_ore", "sc_small", "sc_mid", "sc_large",
        "sc_shipyard", "sc_capital", "sc_garage", "sc_attrition", "sc_missile"
    };

    /** 支持实时切换的 FlatLaf 主题名称列表。 */
    private static final String[] THEME_NAMES = {
        "FlatLaf 深色", "FlatLaf Darcula", "FlatLaf Mac 深色", "FlatLaf 浅色"
    };

    /** 运行时目录（即 RW3D-1.4.11/runtime）。 */
    private final Path runtimeDir;
    /** RW3D-1.4.11 发行根目录。 */
    private final Path rw3dRoot;
    /** 当前 RW3D-ModelStudio 工具根目录（从 CodeSource 自动解析）。 */
    private final Path studioRoot;
    /** {@code models.txt} 文件路径。 */
    private final Path modelsTxtPath;
    /** 自定义 3D 模型 JSON 存放目录（runtime/custom_models）。 */
    private final Path customModelsDir;
    /** 补丁版类文件输出目录（RW3D-1.4.11/custom_classes）。 */
    private final Path customClassesDir;

    /** {@code models.txt} 原始基线数据（用于脏检查与一键还原）。 */
    private LinkedHashMap<String, ModelStudioSpec.ModelsTxtEntry> origModels;
    /** {@code models.txt} 当前内存工作副本。 */
    private LinkedHashMap<String, ModelStudioSpec.ModelsTxtEntry> workModels;
    /** 自定义 3D 模型原始基线数据。 */
    private Map<String, ModelStudioSpec.CustomModelDef> origCustom = new LinkedHashMap<>();
    /** 自定义 3D 模型当前内存工作副本。 */
    private Map<String, ModelStudioSpec.CustomModelDef> workCustom = new LinkedHashMap<>();

    /** 中央 3D OpenGL 实时渲染视口。 */
    private StudioViewport viewport;
    /** 当前选中的单位 ID。 */
    private String selectedUnitId = "tank";
    /** 防止程序化刷新 UI 控件时反向触发编辑监听器。 */
    private boolean updatingUI = false;

    // 左侧单位浏览器控件
    private JTextField searchField;
    private JComboBox<String> categoryFilter;
    private final DefaultListModel<UnitItem> unitListModel = new DefaultListModel<>();
    private JList<UnitItem> unitList;
    private JLabel spritePreviewLabel;

    // 底部状态栏标签
    private JLabel statusLabel;

    // 右侧选项卡 1：基础微调控件
    private JSpinner txtScaleSpinner, txtFramesSpinner;
    private JCheckBox txtTurnBodyBox;
    private JTextField txtSpriteField, txtBackSpriteField, txtDeadSpriteField;
    private JCheckBox hasCustomBox, replaceBaseBox;
    private JSpinner sxSpin, sySpin, szSpin, oxSpin, oySpin, ozSpin, yawOffSpin;
    private JSlider turretYawSlider, shieldSlider;

    // 右侧选项卡 2：3D 部件拼装/生成控件
    private final DefaultListModel<ModelStudioSpec.PartSpec> partListModel = new DefaultListModel<>();
    private JList<ModelStudioSpec.PartSpec> partList;
    private JTextField pNameField, pObjField;
    private JComboBox<String> pTypeBox, pAttachBox, pColorBox;
    private JSpinner pxSpin, pySpin, pzSpin, pwSpin, plSpin, phSpin, prxSpin, prySpin, przSpin;
    private JSpinner pTeamSpin, pRoughSpin, pGlowSpin;
    private JCheckBox pEnabledBox;
    private JButton pRgbBtn;

    // 右侧选项卡 3：models.txt 挂点编辑器控件
    private final DefaultListModel<ModelStudioSpec.PieceEntry> pieceListModel = new DefaultListModel<>();
    private JList<ModelStudioSpec.PieceEntry> pieceList;
    private JComboBox<String> pcTypeBox;
    private JTextField pcSpriteField, pcLegField, pcXField, pcYField, pcIdxField, pcRotField, pcScaleField, pcArmField, pcHipXField, pcHipYField;

    /** 2D 缩略图缓存，避免切换单位时重复解码 PNG。 */
    private final Map<String, ImageIcon> iconCache = new HashMap<>();

    /** 左侧单位列表的数据项模型。 */
    private static final class UnitItem {
        final String id;
        final String kind;
        final String category;
        final boolean outpost;
        final boolean modified;

        UnitItem(String id, String kind, String category, boolean outpost, boolean modified) {
            this.id = id;
            this.kind = kind;
            this.category = category;
            this.outpost = outpost;
            this.modified = modified;
        }

        @Override
        public String toString() {
            return (modified ? "● " : "") + id;
        }
    }

    /**
     * 初始化主窗口、加载 RW3D-1.4.11 项目数据并构建三栏 FlatLaf 界面。
     *
     * @throws Exception 初始化 OpenGL 视口或读取数据失败时抛出
     */
    public ModelStudioApp() throws Exception {
        super("RW3D-1.4.11 单位模型预览与修改工具 (Model Studio · FlatLaf)");
        this.runtimeDir = Path.of("").toAbsolutePath().normalize();
        this.rw3dRoot = runtimeDir.getParent();

        // 从当前类所在的 target/classes、target/*.jar 或旧版 bin/ 路径自动定位 RW3D-ModelStudio 根目录
        Path detectedStudio = null;
        try {
            Path loc = Path.of(ModelStudioApp.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (Files.isRegularFile(loc) && loc.getParent() != null) {
                loc = loc.getParent();
            }
            if (loc.getFileName() != null && "classes".equalsIgnoreCase(loc.getFileName().toString())
                && loc.getParent() != null && loc.getParent().getFileName() != null
                && "target".equalsIgnoreCase(loc.getParent().getFileName().toString())) {
                detectedStudio = loc.getParent().getParent();
            } else if (loc.getFileName() != null && "target".equalsIgnoreCase(loc.getFileName().toString())) {
                detectedStudio = loc.getParent();
            } else if (loc.getParent() != null) {
                detectedStudio = loc.getParent();
            }
        } catch (Exception ignored) {}
        this.studioRoot = detectedStudio != null
            ? detectedStudio
            : rw3dRoot.getParent().resolve("RWX").resolve("RW3D-ModelStudio");

        this.modelsTxtPath = runtimeDir.resolve("models.txt");
        this.customModelsDir = runtimeDir.resolve("custom_models");
        this.customClassesDir = rw3dRoot.resolve("custom_classes");

        // 启用编辑器预览模式，使 CustomModelRuntime 优先读取内存表
        CustomModelRuntime.studioMode = true;
        CustomModelRuntime.studioObjBaseDir = customModelsDir;

        loadProjectData();
        buildUI();
        refreshUnitList();
        selectUnit("tank");

        setSize(1460, 890);
        setMinimumSize(new Dimension(1140, 680));
        setLocationRelativeTo(null);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (viewport != null) viewport.stopLoop();
                dispose();
                System.exit(0);
            }
        });
    }

    /** 从磁盘读取 {@code models.txt} 以及已有的 {@code custom_models/*.json} 覆盖定义。 */
    private void loadProjectData() throws IOException {
        origModels = ModelStudioSpec.readModelsTxt(modelsTxtPath);
        workModels = new LinkedHashMap<>();
        for (Map.Entry<String, ModelStudioSpec.ModelsTxtEntry> e : origModels.entrySet()) {
            workModels.put(e.getKey(), new ModelStudioSpec.ModelsTxtEntry(e.getValue()));
        }
        origCustom.clear();
        workCustom.clear();
        if (Files.isDirectory(customModelsDir)) {
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(customModelsDir, "*.json")) {
                for (Path p : ds) {
                    try {
                        ModelStudioSpec.CustomModelDef d = ModelStudioSpec.CustomModelDef.load(p);
                        if (d.unitId == null || d.unitId.isEmpty()) {
                            String fn = p.getFileName().toString();
                            d.unitId = fn.substring(0, fn.length() - 5);
                        }
                        origCustom.put(d.unitId, new ModelStudioSpec.CustomModelDef(d));
                        workCustom.put(d.unitId, new ModelStudioSpec.CustomModelDef(d));
                        CustomModelRuntime.setStudioOverride(d.unitId, d);
                    } catch (Exception ex) {
                        System.err.println("跳过无效自定义模型 JSON: " + p + " -> " + ex.getMessage());
                    }
                }
            }
        }
    }

    /** 初始化 FlatLaf 现代圆角与分隔线视觉参数（必须在创建 Swing 组件之前调用）。 */
    private static void setupFlatLafDefaults() {
        UIManager.put("Button.arc", 8);
        UIManager.put("Component.arc", 8);
        UIManager.put("TextComponent.arc", 8);
        UIManager.put("ProgressBar.arc", 8);
        UIManager.put("ScrollBar.thumbArc", 999);
        UIManager.put("ScrollBar.width", 10);
        UIManager.put("TabbedPane.showTabSeparators", true);
        UIManager.put("TabbedPane.tabType", "card");
        UIManager.put("TitlePane.unifiedBackground", true);
        FlatDarkLaf.setup();
    }

    /** 根据下拉框选项实时切换 FlatLaf 主题并刷新全部已挂载组件。 */
    private void switchTheme(String themeName) {
        try {
            switch (themeName) {
                case "FlatLaf Darcula":
                    UIManager.setLookAndFeel(new FlatDarculaLaf());
                    break;
                case "FlatLaf Mac 深色":
                    UIManager.setLookAndFeel(new FlatMacDarkLaf());
                    break;
                case "FlatLaf 浅色":
                    UIManager.setLookAndFeel(new FlatIntelliJLaf());
                    break;
                default:
                    UIManager.setLookAndFeel(new FlatDarkLaf());
                    break;
            }
            FlatLaf.updateUI();
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "切换主题失败: " + ex.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
        }
    }

    /** 构建主界面三栏分割布局（左：单位列表；中：3D 视口与工具栏；右：属性编辑器；底：同步栏）。 */
    private void buildUI() throws Exception {
        setLayout(new BorderLayout(0, 0));

        viewport = new StudioViewport();
        viewport.setOnCameraChanged(this::updateStatusBar);

        JPanel left = buildLeftPanel();
        JPanel center = buildCenterPanel();
        JPanel right = buildRightPanel();
        JPanel bottom = buildBottomBar();

        JSplitPane splitRight = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, center, right);
        splitRight.setResizeWeight(1.0);
        splitRight.setDividerSize(5);
        splitRight.setBorder(null);

        JSplitPane splitMain = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, splitRight);
        splitMain.setDividerLocation(270);
        splitMain.setDividerSize(5);
        splitMain.setBorder(null);

        add(splitMain, BorderLayout.CENTER);
        add(bottom, BorderLayout.SOUTH);

        // 定期刷新底部状态栏的 FPS 与相机角度显示
        new javax.swing.Timer(400, e -> updateStatusBar()).start();
    }

    /** 构建左侧单位搜索、分类筛选、原版 2D 预览与快速生成面板。 */
    private JPanel buildLeftPanel() {
        JPanel p = new JPanel(new BorderLayout(6, 6));
        p.setBorder(new EmptyBorder(8, 8, 8, 6));
        p.setPreferredSize(new Dimension(270, 600));

        JPanel top = new JPanel(new GridLayout(0, 1, 4, 6));
        JLabel title = new JLabel("单位列表 (RW3D-1.4.11)");
        title.putClientProperty(FlatClientProperties.STYLE, "font: bold +1");
        top.add(title);

        searchField = new JTextField();
        searchField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "搜索单位 ID 或分类…");
        searchField.putClientProperty(FlatClientProperties.TEXT_FIELD_SHOW_CLEAR_BUTTON, true);
        searchField.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { refreshUnitList(); }
            public void removeUpdate(DocumentEvent e) { refreshUnitList(); }
            public void changedUpdate(DocumentEvent e) { refreshUnitList(); }
        });
        top.add(searchField);

        categoryFilter = new JComboBox<>(new String[]{
            "全部", "车辆坦克", "空军", "海军", "机甲蜘蛛", "建筑炮塔", "虫族", "UEE建筑", "已修改"
        });
        categoryFilter.addActionListener(e -> refreshUnitList());
        top.add(categoryFilter);
        p.add(top, BorderLayout.NORTH);

        unitList = new JList<>(unitListModel);
        unitList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        unitList.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                JLabel l = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                UnitItem ui = (UnitItem) value;
                l.setBorder(new EmptyBorder(4, 8, 4, 8));
                l.setText((ui.modified ? "● " : "  ") + ui.id + "  [" + ui.category + "]");
                if (!isSelected && ui.modified) {
                    l.setForeground(new Color(52, 211, 153));
                }
                return l;
            }
        });
        unitList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && !updatingUI) {
                UnitItem item = unitList.getSelectedValue();
                if (item != null) selectUnit(item.id);
            }
        });
        p.add(new JScrollPane(unitList), BorderLayout.CENTER);

        JPanel foot = new JPanel(new BorderLayout(4, 6));
        spritePreviewLabel = new JLabel("2D 原图预览", SwingConstants.CENTER);
        spritePreviewLabel.setPreferredSize(new Dimension(120, 74));
        spritePreviewLabel.setBorder(BorderFactory.createEtchedBorder());
        foot.add(spritePreviewLabel, BorderLayout.NORTH);

        JPanel btns = new JPanel(new GridLayout(1, 2, 6, 0));
        JButton genBtn = new JButton("+ 生成模型");
        genBtn.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_ROUND_RECT);
        genBtn.putClientProperty("JButton.buttonType", "default");
        genBtn.addActionListener(e -> onNewTemplateDialog());

        JButton objBtn = new JButton("导入 .obj");
        objBtn.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_ROUND_RECT);
        objBtn.addActionListener(e -> onImportObjPart(true));

        btns.add(genBtn);
        btns.add(objBtn);
        foot.add(btns, BorderLayout.SOUTH);
        p.add(foot, BorderLayout.SOUTH);
        return p;
    }

    /** 构建中央顶部渲染工具栏、3D OpenGL 视口与底部状态栏。 */
    private JPanel buildCenterPanel() {
        JPanel p = new JPanel(new BorderLayout());

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6));
        bar.setBorder(new EmptyBorder(2, 4, 2, 4));

        bar.add(new JLabel("阵营色:"));
        for (int rgb : TEAM_COLORS) {
            JButton cb = new JButton();
            cb.setPreferredSize(new Dimension(20, 20));
            cb.setBackground(new Color(rgb));
            cb.setToolTipText(String.format("#%06X", rgb));
            cb.putClientProperty(FlatClientProperties.STYLE, "arc: 999; margin: 0,0,0,0");
            cb.addActionListener(e -> viewport.teamRgb = rgb);
            bar.add(cb);
        }

        JComboBox<String> finishBox = new JComboBox<>(new String[]{ "默认涂装", "钢灰", "沙漠", "冷蓝" });
        finishBox.addActionListener(e -> viewport.finishPreset = finishBox.getSelectedIndex());
        bar.add(finishBox);

        JComboBox<String> lodBox = new JComboBox<>(new String[]{ "LOD: Full", "LOD: Medium", "LOD: Far" });
        lodBox.addActionListener(e -> viewport.lodLevel = lodBox.getSelectedIndex());
        bar.add(lodBox);

        JToggleButton spinBtn = new JToggleButton("自动旋转", true);
        spinBtn.addActionListener(e -> viewport.autoSpin = spinBtn.isSelected());
        bar.add(spinBtn);

        JToggleButton wireBtn = new JToggleButton("线框", false);
        wireBtn.addActionListener(e -> viewport.wireframe = wireBtn.isSelected());
        bar.add(wireBtn);

        JToggleButton wreckBtn = new JToggleButton("残骸", false);
        wreckBtn.addActionListener(e -> viewport.wrecked = wreckBtn.isSelected());
        bar.add(wreckBtn);

        JToggleButton platBtn = new JToggleButton("转台", true);
        platBtn.addActionListener(e -> viewport.showPlatform = platBtn.isSelected());
        bar.add(platBtn);

        JToggleButton axesBtn = new JToggleButton("坐标轴", true);
        axesBtn.addActionListener(e -> viewport.showAxes = axesBtn.isSelected());
        bar.add(axesBtn);

        JToggleButton perspBtn = new JToggleButton("透视", true);
        perspBtn.addActionListener(e -> viewport.perspective = perspBtn.isSelected());
        bar.add(perspBtn);

        JButton resetCam = new JButton("重置视角");
        resetCam.addActionListener(e -> viewport.resetCameraForUnit(selectedUnitId, viewport.currentKind, viewport.isOutpost));
        bar.add(resetCam);

        JButton pngBtn = new JButton("导出 PNG");
        pngBtn.addActionListener(e -> onExportPng());
        bar.add(pngBtn);

        JButton expObjBtn = new JButton("导出 .obj");
        expObjBtn.addActionListener(e -> onExportObj(false));
        bar.add(expObjBtn);

        // FlatLaf 实时主题切换下拉框
        bar.add(new JLabel("主题:"));
        JComboBox<String> themeBox = new JComboBox<>(THEME_NAMES);
        themeBox.addActionListener(e -> switchTheme((String) themeBox.getSelectedItem()));
        bar.add(themeBox);

        p.add(bar, BorderLayout.NORTH);
        p.add(viewport, BorderLayout.CENTER);

        statusLabel = new JLabel("就绪 | 左键拖拽旋转 · 右键拖拽平移 · 滚轮缩放 · 双击重置视角");
        statusLabel.setBorder(new EmptyBorder(5, 10, 5, 10));
        statusLabel.putClientProperty(FlatClientProperties.STYLE, "font: -1");
        p.add(statusLabel, BorderLayout.SOUTH);
        return p;
    }

    /** 构建右侧三栏编辑选项卡。 */
    private JPanel buildRightPanel() {
        JTabbedPane tabs = new JTabbedPane();
        tabs.setPreferredSize(new Dimension(380, 600));
        tabs.setMinimumSize(new Dimension(340, 400));
        tabs.addTab("基础微调", new JScrollPane(buildBasicTab()));
        tabs.addTab("3D 部件拼装/生成", buildPartsTab());
        tabs.addTab("挂点 (models.txt)", buildPiecesTab());

        JPanel wrap = new JPanel(new BorderLayout());
        wrap.add(tabs, BorderLayout.CENTER);
        return wrap;
    }

    /** 选项卡 1：基础 {@code models.txt} 参数、整体 3D 变换覆盖与实时预览滑块。 */
    private JPanel buildBasicTab() {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBorder(new EmptyBorder(10, 10, 10, 10));

        JPanel g1 = groupPanel("models.txt 基础参数");
        txtScaleSpinner = doubleSpin(1.0, 0.1, 8.0, 0.05);
        txtFramesSpinner = new JSpinner(new SpinnerNumberModel(1, 1, 32, 1));
        txtTurnBodyBox = new JCheckBox("允许车身随目标转向 (turnBody)");
        txtSpriteField = new JTextField();
        txtBackSpriteField = new JTextField();
        txtDeadSpriteField = new JTextField();
        addRow(g1, "缩放 (scale):", txtScaleSpinner);
        addRow(g1, "帧数 (frames):", txtFramesSpinner);
        addRow(g1, "主体贴图:", txtSpriteField);
        addRow(g1, "底图/背板:", txtBackSpriteField);
        addRow(g1, "残骸贴图:", txtDeadSpriteField);
        g1.add(txtTurnBodyBox);
        p.add(g1);

        txtScaleSpinner.addChangeListener(e -> applyBasicTxtEdit());
        txtFramesSpinner.addChangeListener(e -> applyBasicTxtEdit());
        txtTurnBodyBox.addActionListener(e -> applyBasicTxtEdit());
        addDocHook(txtSpriteField, this::applyBasicTxtEdit);
        addDocHook(txtBackSpriteField, this::applyBasicTxtEdit);
        addDocHook(txtDeadSpriteField, this::applyBasicTxtEdit);

        p.add(Box.createVerticalStrut(10));

        JPanel g2 = groupPanel("3D 模型变换覆盖 (custom_models)");
        hasCustomBox = new JCheckBox("启用该单位的 3D 自定义覆盖");
        replaceBaseBox = new JCheckBox("完全替换原版 3D 模型（否则叠加在原版上）");
        sxSpin = doubleSpin(1.0, 0.1, 5.0, 0.05);
        sySpin = doubleSpin(1.0, 0.1, 5.0, 0.05);
        szSpin = doubleSpin(1.0, 0.1, 5.0, 0.05);
        oxSpin = doubleSpin(0.0, -80.0, 80.0, 0.5);
        oySpin = doubleSpin(0.0, -80.0, 80.0, 0.5);
        ozSpin = doubleSpin(0.0, -80.0, 80.0, 0.5);
        yawOffSpin = doubleSpin(0.0, -180.0, 180.0, 1.0);
        g2.add(hasCustomBox);
        g2.add(replaceBaseBox);
        addRow(g2, "X 缩放 (宽):", sxSpin);
        addRow(g2, "Y 缩放 (长):", sySpin);
        addRow(g2, "Z 缩放 (高):", szSpin);
        addRow(g2, "X 偏移:", oxSpin);
        addRow(g2, "Y 偏移:", oySpin);
        addRow(g2, "Z 偏移:", ozSpin);
        addRow(g2, "朝向偏角 (°):", yawOffSpin);
        p.add(g2);

        hasCustomBox.addActionListener(e -> {
            if (updatingUI) return;
            if (hasCustomBox.isSelected()) {
                ensureCustomDef(selectedUnitId);
            } else {
                workCustom.remove(selectedUnitId);
                CustomModelRuntime.setStudioOverride(selectedUnitId, null);
            }
            refreshUnitListKeepSelection();
            syncPanelsFromSelection();
        });
        replaceBaseBox.addActionListener(e -> applyCustomTransformEdit());
        for (JSpinner sp : new JSpinner[]{ sxSpin, sySpin, szSpin, oxSpin, oySpin, ozSpin, yawOffSpin }) {
            sp.addChangeListener(e -> applyCustomTransformEdit());
        }

        p.add(Box.createVerticalStrut(10));

        JPanel g3 = groupPanel("实时预览控制");
        turretYawSlider = new JSlider(-180, 180, 0);
        turretYawSlider.addChangeListener(e -> CustomModelRuntime.studioTurretYaw = turretYawSlider.getValue());
        shieldSlider = new JSlider(0, 100, 0);
        shieldSlider.addChangeListener(e -> viewport.shieldCoat = shieldSlider.getValue() / 100f);
        addRow(g3, "预览炮塔角:", turretYawSlider);
        addRow(g3, "能量护盾:", shieldSlider);
        p.add(g3);
        p.add(Box.createVerticalGlue());
        return p;
    }

    /** 选项卡 2：自定义 3D 部件增删改查、模板套用与 OBJ 部件导入。 */
    private JPanel buildPartsTab() {
        JPanel p = new JPanel(new BorderLayout(6, 6));
        p.setBorder(new EmptyBorder(8, 8, 8, 8));

        JPanel top = new JPanel(new BorderLayout(4, 6));
        partList = new JList<>(partListModel);
        partList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        partList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && !updatingUI) loadPartIntoEditor();
        });
        JScrollPane sp = new JScrollPane(partList);
        sp.setPreferredSize(new Dimension(320, 180));
        top.add(sp, BorderLayout.CENTER);

        JPanel bRow = new JPanel(new GridLayout(2, 3, 4, 4));
        JButton addB = new JButton("+ 添加部件");
        addB.addActionListener(e -> onAddPart());
        JButton dupB = new JButton("复制部件");
        dupB.addActionListener(e -> onDupPart());
        JButton delB = new JButton("删除部件");
        delB.addActionListener(e -> onDelPart());
        JButton tplB = new JButton("套用模板");
        tplB.addActionListener(e -> onApplyTemplateToCurrent());
        JButton objB = new JButton("导入 .obj 部件");
        objB.addActionListener(e -> onImportObjPart(false));
        JButton clrB = new JButton("清空部件");
        clrB.addActionListener(e -> {
            ModelStudioSpec.CustomModelDef d = workCustom.get(selectedUnitId);
            if (d != null) {
                d.parts.clear();
                CustomModelRuntime.setStudioOverride(selectedUnitId, d);
                refreshPartsList();
            }
        });
        bRow.add(addB); bRow.add(dupB); bRow.add(delB);
        bRow.add(tplB); bRow.add(objB); bRow.add(clrB);
        top.add(bRow, BorderLayout.SOUTH);
        p.add(top, BorderLayout.NORTH);

        JPanel form = groupPanel("部件属性（实时更新 3D）");
        pNameField = new JTextField();
        pTypeBox = new JComboBox<>(ModelStudioSpec.PART_TYPES);
        pAttachBox = new JComboBox<>(new String[]{ "body", "turret" });
        pColorBox = new JComboBox<>(ModelStudioSpec.COLOR_PRESETS);
        pRgbBtn = new JButton("选择颜色");
        pEnabledBox = new JCheckBox("启用显示");
        pObjField = new JTextField();
        pxSpin = doubleSpin(0, -100, 100, 0.5);
        pySpin = doubleSpin(0, -100, 100, 0.5);
        pzSpin = doubleSpin(0, -100, 100, 0.5);
        pwSpin = doubleSpin(6, 0.1, 100, 0.5);
        plSpin = doubleSpin(8, 0.1, 100, 0.5);
        phSpin = doubleSpin(4, 0.1, 100, 0.5);
        prxSpin = doubleSpin(0, -180, 180, 2);
        prySpin = doubleSpin(0, -180, 180, 2);
        przSpin = doubleSpin(0, -180, 180, 2);
        pTeamSpin = doubleSpin(0, 0, 1, 0.05);
        pRoughSpin = doubleSpin(0.45, 0.05, 0.98, 0.05);
        pGlowSpin = doubleSpin(0, 0, 1, 0.05);

        addRow(form, "名称:", pNameField);
        addRow(form, "几何类型:", pTypeBox);
        addRow(form, "挂接部位:", pAttachBox);
        addRow(form, "材质色:", pColorBox);
        addRow(form, "自定义色:", pRgbBtn);
        addRow(form, "X / 位置:", pxSpin);
        addRow(form, "Y / 前后:", pySpin);
        addRow(form, "Z / 高度:", pzSpin);
        addRow(form, "宽/直径 W:", pwSpin);
        addRow(form, "长 L:", plSpin);
        addRow(form, "高 H:", phSpin);
        addRow(form, "旋转 X (°):", prxSpin);
        addRow(form, "旋转 Y (°):", prySpin);
        addRow(form, "旋转 Z (°):", przSpin);
        addRow(form, "阵营色权重:", pTeamSpin);
        addRow(form, "粗糙度:", pRoughSpin);
        addRow(form, "自发光:", pGlowSpin);
        addRow(form, "OBJ 文件:", pObjField);
        form.add(pEnabledBox);

        pRgbBtn.addActionListener(e -> {
            ModelStudioSpec.PartSpec ps = getSelectedPart();
            if (ps == null) return;
            Color c = JColorChooser.showDialog(this, "选择自定义部件颜色", new Color(ps.customRgb));
            if (c != null) {
                ps.colorPreset = "CUSTOM";
                ps.customRgb = c.getRGB() & 0xFFFFFF;
                pColorBox.setSelectedItem("CUSTOM");
                pRgbBtn.setBackground(c);
                commitPartChange();
            }
        });
        addDocHook(pNameField, this::applyPartEditor);
        addDocHook(pObjField, this::applyPartEditor);
        pTypeBox.addActionListener(e -> applyPartEditor());
        pAttachBox.addActionListener(e -> applyPartEditor());
        pColorBox.addActionListener(e -> applyPartEditor());
        pEnabledBox.addActionListener(e -> applyPartEditor());
        for (JSpinner s : new JSpinner[]{ pxSpin, pySpin, pzSpin, pwSpin, plSpin, phSpin, prxSpin, prySpin, przSpin, pTeamSpin, pRoughSpin, pGlowSpin }) {
            s.addChangeListener(e -> applyPartEditor());
        }

        p.add(new JScrollPane(form), BorderLayout.CENTER);
        return p;
    }

    /** 选项卡 3：编辑原版 {@code models.txt} 炮塔/机械臂/腿部挂点。 */
    private JPanel buildPiecesTab() {
        JPanel p = new JPanel(new BorderLayout(6, 6));
        p.setBorder(new EmptyBorder(8, 8, 8, 8));

        JPanel top = new JPanel(new BorderLayout(4, 6));
        pieceList = new JList<>(pieceListModel);
        pieceList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        pieceList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && !updatingUI) loadPieceIntoEditor();
        });
        JScrollPane sp = new JScrollPane(pieceList);
        sp.setPreferredSize(new Dimension(320, 170));
        top.add(sp, BorderLayout.CENTER);

        JPanel br = new JPanel(new GridLayout(1, 2, 6, 0));
        JButton add = new JButton("+ 添加挂点");
        add.addActionListener(e -> {
            ModelStudioSpec.ModelsTxtEntry me = workModels.get(selectedUnitId);
            if (me == null) return;
            ModelStudioSpec.PieceEntry np = new ModelStudioSpec.PieceEntry();
            np.type = "turret";
            np.sprite = me.sprite;
            me.pieces.add(np);
            viewport.reloadRig(selectedUnitId, me);
            refreshPiecesList();
            pieceList.setSelectedIndex(me.pieces.size() - 1);
            refreshUnitListKeepSelection();
        });
        JButton del = new JButton("删除挂点");
        del.addActionListener(e -> {
            ModelStudioSpec.ModelsTxtEntry me = workModels.get(selectedUnitId);
            int idx = pieceList.getSelectedIndex();
            if (me == null || idx < 0 || idx >= me.pieces.size()) return;
            me.pieces.remove(idx);
            viewport.reloadRig(selectedUnitId, me);
            refreshPiecesList();
            refreshUnitListKeepSelection();
        });
        br.add(add); br.add(del);
        top.add(br, BorderLayout.SOUTH);
        p.add(top, BorderLayout.NORTH);

        JPanel form = groupPanel("挂点详情（实时重建原版 Rig）");
        pcTypeBox = new JComboBox<>(new String[]{ "turret", "arm", "leg", "claw" });
        pcSpriteField = new JTextField();
        pcXField = new JTextField();
        pcYField = new JTextField();
        pcIdxField = new JTextField();
        pcRotField = new JTextField();
        pcScaleField = new JTextField();
        pcLegField = new JTextField();
        pcArmField = new JTextField();
        pcHipXField = new JTextField();
        pcHipYField = new JTextField();
        addRow(form, "类型:", pcTypeBox);
        addRow(form, "部件贴图:", pcSpriteField);
        addRow(form, "偏移 X:", pcXField);
        addRow(form, "偏移 Y:", pcYField);
        addRow(form, "炮塔编号:", pcIdxField);
        addRow(form, "角度 rot:", pcRotField);
        addRow(form, "缩放 scale:", pcScaleField);
        addRow(form, "腿部贴图:", pcLegField);
        addRow(form, "机械臂 idx:", pcArmField);
        addRow(form, "关节 hipX:", pcHipXField);
        addRow(form, "关节 hipY:", pcHipYField);

        pcTypeBox.addActionListener(e -> applyPieceEditor());
        for (JTextField tf : new JTextField[]{ pcSpriteField, pcLegField, pcXField, pcYField, pcIdxField, pcRotField, pcScaleField, pcArmField, pcHipXField, pcHipYField }) {
            addDocHook(tf, this::applyPieceEditor);
        }
        p.add(new JScrollPane(form), BorderLayout.CENTER);
        return p;
    }

    /** 构建底部操作栏：导出到 RWX、还原、修改清单与一键同步。 */
    private JPanel buildBottomBar() {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 8));
        p.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, UIManager.getColor("Component.borderColor")));

        JButton expRwx = new JButton("导出 .obj 到 RWX");
        expRwx.addActionListener(e -> onExportObj(true));
        p.add(expRwx);

        JButton revertBtn = new JButton("还原当前单位");
        revertBtn.addActionListener(e -> onRevertCurrent());
        p.add(revertBtn);

        JButton diffBtn = new JButton("查看修改清单");
        diffBtn.addActionListener(e -> onShowDiffDialog());
        p.add(diffBtn);

        JButton syncBtn = new JButton("确认并同步到 RW3D-1.4.11");
        syncBtn.putClientProperty("JButton.buttonType", "default");
        syncBtn.putClientProperty(FlatClientProperties.STYLE, "font: bold; background: #2563eb; foreground: #ffffff");
        syncBtn.addActionListener(e -> onSyncToProject());
        p.add(syncBtn);
        return p;
    }

    // =========================================================================
    // 单位列表筛选与切换逻辑
    // =========================================================================

    /** 将单位 ID 映射为左侧中文分类标签。 */
    private String categorize(String id, boolean outpost) {
        if (outpost) return "UEE建筑";
        String k = Models.classify(null, id);
        if ("plane".equals(k) || "heli".equals(k)) return "空军";
        if ("ship".equals(k) || "sub".equals(k)) return "海军";
        if ("mech".equals(k) || "spider".equals(k) || "module".equals(k)) return "机甲蜘蛛";
        if ("insect".equals(k)) return "虫族";
        if ("hq".equals(k) || "factory".equals(k) || "tower".equals(k) || "mine".equals(k)
            || "power".equals(k) || "repair".equals(k) || "laser".equals(k)
            || "silo".equals(k) || "wall".equals(k) || "radar".equals(k) || "depot".equals(k)
            || "crystal".equals(k) || "cargo".equals(k) || "tree".equals(k)) return "建筑炮塔";
        return "车辆坦克";
    }

    /** 检查指定单位相对磁盘基线是否产生未同步改动。 */
    private boolean isUnitModified(String id) {
        if (!Objects.equals(origModels.get(id), workModels.get(id))) return true;
        return !Objects.equals(origCustom.get(id), workCustom.get(id));
    }

    private void refreshUnitList() {
        refreshUnitListInternal(selectedUnitId);
    }

    private void refreshUnitListKeepSelection() {
        refreshUnitListInternal(selectedUnitId);
    }

    /** 按搜索关键字与分类过滤重建左侧单位列表，并尽量保留当前选中项。 */
    private void refreshUnitListInternal(String keepId) {
        String q = searchField == null ? "" : searchField.getText().trim().toLowerCase(Locale.ROOT);
        String cat = categoryFilter == null ? "全部" : (String) categoryFilter.getSelectedItem();

        updatingUI = true;
        try {
            unitListModel.clear();
            int sel = -1;
            Set<String> allIds = new TreeSet<>(workModels.keySet());
            allIds.addAll(workCustom.keySet());
            for (String oid : OUTPOST_IDS) allIds.add(oid);
            Set<String> outpostSet = new HashSet<>(Arrays.asList(OUTPOST_IDS));

            for (String id : allIds) {
                boolean isOut = outpostSet.contains(id) && !workModels.containsKey(id);
                String kind = isOut ? "outpost" : Models.classify(null, id);
                String c = categorize(id, isOut);
                boolean mod = isUnitModified(id);
                if (!q.isEmpty() && !id.toLowerCase(Locale.ROOT).contains(q) && !c.contains(q)) continue;
                if ("已修改".equals(cat) && !mod) continue;
                if (!"全部".equals(cat) && !"已修改".equals(cat) && !cat.equals(c)) continue;
                if (id.equals(keepId)) sel = unitListModel.size();
                unitListModel.addElement(new UnitItem(id, kind, c, isOut, mod));
            }
            if (sel >= 0) {
                unitList.setSelectedIndex(sel);
                unitList.ensureIndexIsVisible(sel);
            }
        } finally {
            updatingUI = false;
        }
    }

    /** 切换当前预览单位，重置相机视角并刷新右侧属性面板与 2D 预览图。 */
    private void selectUnit(String id) {
        selectedUnitId = id;
        Set<String> outpostSet = new HashSet<>(Arrays.asList(OUTPOST_IDS));
        boolean isOut = outpostSet.contains(id) && !workModels.containsKey(id);
        String kind = isOut ? "outpost" : Models.classify(null, id);

        viewport.currentUnitId = id;
        viewport.currentKind = kind;
        viewport.isOutpost = isOut;
        viewport.resetCameraForUnit(id, kind, isOut);

        update2DSpritePreview(id);
        syncPanelsFromSelection();
        updateStatusBar();
    }

    /** 加载并缩放显示单位原有的 2D 头像或贴图预览。 */
    private void update2DSpritePreview(String id) {
        ImageIcon ic = iconCache.get(id);
        if (ic == null) {
            Path p = runtimeDir.resolve("portraits").resolve(id + ".png");
            if (!Files.isRegularFile(p)) {
                ModelStudioSpec.ModelsTxtEntry me = workModels.get(id);
                if (me != null && !me.sprite.isEmpty()) p = runtimeDir.resolve(me.sprite);
            }
            if (Files.isRegularFile(p)) {
                try {
                    BufferedImage img = ImageIO.read(p.toFile());
                    if (img != null) {
                        int max = 66;
                        double s = Math.min((double) max / img.getWidth(), (double) max / img.getHeight());
                        int nw = Math.max(1, (int) Math.round(img.getWidth() * s));
                        int nh = Math.max(1, (int) Math.round(img.getHeight() * s));
                        ic = new ImageIcon(img.getScaledInstance(nw, nh, Image.SCALE_SMOOTH));
                        iconCache.put(id, ic);
                    }
                } catch (IOException ignored) {}
            }
        }
        if (ic != null) {
            spritePreviewLabel.setIcon(ic);
            spritePreviewLabel.setText(null);
        } else {
            spritePreviewLabel.setIcon(null);
            spritePreviewLabel.setText("无 2D 预览图");
        }
    }

    /** 将当前单位的数据同步回右侧三个编辑选项卡。 */
    private void syncPanelsFromSelection() {
        updatingUI = true;
        try {
            ModelStudioSpec.ModelsTxtEntry me = workModels.get(selectedUnitId);
            boolean hasTxt = (me != null);
            txtScaleSpinner.setEnabled(hasTxt);
            txtFramesSpinner.setEnabled(hasTxt);
            txtTurnBodyBox.setEnabled(hasTxt);
            txtSpriteField.setEnabled(hasTxt);
            txtBackSpriteField.setEnabled(hasTxt);
            txtDeadSpriteField.setEnabled(hasTxt);
            if (hasTxt) {
                txtScaleSpinner.setValue(parseDouble(me.scale, 1.0));
                txtFramesSpinner.setValue(Math.max(1, (int) parseDouble(me.frames, 1)));
                txtTurnBodyBox.setSelected("true".equalsIgnoreCase(me.turnBody));
                txtSpriteField.setText(me.sprite);
                txtBackSpriteField.setText(me.backSprite);
                txtDeadSpriteField.setText(me.deadSprite);
            } else {
                txtSpriteField.setText(""); txtBackSpriteField.setText(""); txtDeadSpriteField.setText("");
            }

            ModelStudioSpec.CustomModelDef cd = workCustom.get(selectedUnitId);
            hasCustomBox.setSelected(cd != null);
            replaceBaseBox.setEnabled(cd != null);
            for (JSpinner sp : new JSpinner[]{ sxSpin, sySpin, szSpin, oxSpin, oySpin, ozSpin, yawOffSpin }) {
                sp.setEnabled(cd != null);
            }
            if (cd != null) {
                replaceBaseBox.setSelected(cd.replaceBase);
                sxSpin.setValue(cd.scaleX); sySpin.setValue(cd.scaleY); szSpin.setValue(cd.scaleZ);
                oxSpin.setValue(cd.offsetX); oySpin.setValue(cd.offsetY); ozSpin.setValue(cd.offsetZ);
                yawOffSpin.setValue(cd.yawOffset);
            }
            refreshPartsList();
            refreshPiecesList();
        } finally {
            updatingUI = false;
        }
    }

    /** 刷新 3D 自定义部件列表并保留选中索引。 */
    private void refreshPartsList() {
        boolean prev = updatingUI;
        updatingUI = true;
        try {
            int keep = partList.getSelectedIndex();
            partListModel.clear();
            ModelStudioSpec.CustomModelDef cd = workCustom.get(selectedUnitId);
            if (cd != null) {
                for (ModelStudioSpec.PartSpec ps : cd.parts) partListModel.addElement(ps);
            }
            if (partListModel.size() > 0) {
                partList.setSelectedIndex(Math.max(0, Math.min(keep, partListModel.size() - 1)));
            }
        } finally {
            updatingUI = prev;
        }
        loadPartIntoEditor();
    }

    /** 刷新 {@code models.txt} 挂点列表并保留选中索引。 */
    private void refreshPiecesList() {
        boolean prev = updatingUI;
        updatingUI = true;
        try {
            int keep = pieceList.getSelectedIndex();
            pieceListModel.clear();
            ModelStudioSpec.ModelsTxtEntry me = workModels.get(selectedUnitId);
            if (me != null) {
                for (ModelStudioSpec.PieceEntry pe : me.pieces) pieceListModel.addElement(pe);
            }
            if (pieceListModel.size() > 0) {
                pieceList.setSelectedIndex(Math.max(0, Math.min(keep, pieceListModel.size() - 1)));
            }
        } finally {
            updatingUI = prev;
        }
        loadPieceIntoEditor();
    }

    // =========================================================================
    // 实时编辑响应方法
    // =========================================================================

    /** 将基础参数编辑实时应用至工作副本并重载 3D 视口 Rig。 */
    private void applyBasicTxtEdit() {
        if (updatingUI) return;
        ModelStudioSpec.ModelsTxtEntry me = workModels.get(selectedUnitId);
        if (me == null) return;
        me.scale = formatNum(((Number) txtScaleSpinner.getValue()).doubleValue());
        me.frames = String.valueOf(((Number) txtFramesSpinner.getValue()).intValue());
        me.hasTurnBody = true;
        me.turnBody = txtTurnBodyBox.isSelected() ? "true" : "false";
        me.sprite = txtSpriteField.getText().trim();
        me.backSprite = txtBackSpriteField.getText().trim();
        me.deadSprite = txtDeadSpriteField.getText().trim();
        viewport.reloadRig(selectedUnitId, me);
        refreshUnitListKeepSelection();
    }

    /** 确保指定单位存在自定义 3D 覆盖定义，不存在时自动新建并注册到内存覆盖表。 */
    private ModelStudioSpec.CustomModelDef ensureCustomDef(String id) {
        ModelStudioSpec.CustomModelDef cd = workCustom.get(id);
        if (cd == null) {
            cd = new ModelStudioSpec.CustomModelDef(id);
            workCustom.put(id, cd);
        }
        CustomModelRuntime.setStudioOverride(id, cd);
        return cd;
    }

    /** 将整体 3D 缩放/偏移/偏航/替换开关改动实时提交到视口。 */
    private void applyCustomTransformEdit() {
        if (updatingUI) return;
        ModelStudioSpec.CustomModelDef cd = workCustom.get(selectedUnitId);
        if (cd == null) return;
        cd.replaceBase = replaceBaseBox.isSelected();
        cd.scaleX = ((Number) sxSpin.getValue()).doubleValue();
        cd.scaleY = ((Number) sySpin.getValue()).doubleValue();
        cd.scaleZ = ((Number) szSpin.getValue()).doubleValue();
        cd.offsetX = ((Number) oxSpin.getValue()).doubleValue();
        cd.offsetY = ((Number) oySpin.getValue()).doubleValue();
        cd.offsetZ = ((Number) ozSpin.getValue()).doubleValue();
        cd.yawOffset = ((Number) yawOffSpin.getValue()).doubleValue();
        CustomModelRuntime.setStudioOverride(selectedUnitId, cd);
        refreshUnitListKeepSelection();
    }

    /** 返回当前选中的 3D 部件对象（无选中时返回 null）。 */
    private ModelStudioSpec.PartSpec getSelectedPart() {
        ModelStudioSpec.CustomModelDef cd = workCustom.get(selectedUnitId);
        int idx = partList.getSelectedIndex();
        if (cd == null || idx < 0 || idx >= cd.parts.size()) return null;
        return cd.parts.get(idx);
    }

    /** 将选中 3D 部件的属性回填至编辑器表单。 */
    private void loadPartIntoEditor() {
        ModelStudioSpec.PartSpec ps = getSelectedPart();
        boolean en = (ps != null);
        for (JComponent c : new JComponent[]{ pNameField, pTypeBox, pAttachBox, pColorBox, pRgbBtn, pEnabledBox, pObjField,
                pxSpin, pySpin, pzSpin, pwSpin, plSpin, phSpin, prxSpin, prySpin, przSpin, pTeamSpin, pRoughSpin, pGlowSpin }) {
            c.setEnabled(en);
        }
        if (!en) return;
        boolean prev = updatingUI;
        updatingUI = true;
        try {
            pNameField.setText(ps.name);
            pTypeBox.setSelectedItem(ps.type);
            pAttachBox.setSelectedItem(ps.attach);
            pColorBox.setSelectedItem(ps.colorPreset);
            pRgbBtn.setBackground(new Color(ps.resolveRgb()));
            pEnabledBox.setSelected(ps.enabled);
            pObjField.setText(ps.objFile == null ? "" : ps.objFile);
            pxSpin.setValue(ps.x); pySpin.setValue(ps.y); pzSpin.setValue(ps.z);
            pwSpin.setValue(ps.w); plSpin.setValue(ps.l); phSpin.setValue(ps.h);
            prxSpin.setValue(ps.rx); prySpin.setValue(ps.ry); przSpin.setValue(ps.rz);
            pTeamSpin.setValue(ps.teamWeight); pRoughSpin.setValue(ps.roughness); pGlowSpin.setValue(ps.emissive);
        } finally {
            updatingUI = prev;
        }
    }

    /** 将表单中的部件参数写回内存并触发显示列表重编译。 */
    private void applyPartEditor() {
        if (updatingUI) return;
        ModelStudioSpec.PartSpec ps = getSelectedPart();
        if (ps == null) return;
        ps.name = pNameField.getText();
        ps.type = (String) pTypeBox.getSelectedItem();
        ps.attach = (String) pAttachBox.getSelectedItem();
        ps.colorPreset = (String) pColorBox.getSelectedItem();
        pRgbBtn.setBackground(new Color(ps.resolveRgb()));
        ps.enabled = pEnabledBox.isSelected();
        ps.objFile = pObjField.getText().trim();
        ps.x = ((Number) pxSpin.getValue()).doubleValue();
        ps.y = ((Number) pySpin.getValue()).doubleValue();
        ps.z = ((Number) pzSpin.getValue()).doubleValue();
        ps.w = ((Number) pwSpin.getValue()).doubleValue();
        ps.l = ((Number) plSpin.getValue()).doubleValue();
        ps.h = ((Number) phSpin.getValue()).doubleValue();
        ps.rx = ((Number) prxSpin.getValue()).doubleValue();
        ps.ry = ((Number) prySpin.getValue()).doubleValue();
        ps.rz = ((Number) przSpin.getValue()).doubleValue();
        ps.teamWeight = ((Number) pTeamSpin.getValue()).doubleValue();
        ps.roughness = ((Number) pRoughSpin.getValue()).doubleValue();
        ps.emissive = ((Number) pGlowSpin.getValue()).doubleValue();
        commitPartChange();
    }

    /** 通知运行时重编当前单位的 3D 显示列表并刷新列表文本。 */
    private void commitPartChange() {
        ModelStudioSpec.CustomModelDef cd = workCustom.get(selectedUnitId);
        if (cd == null) return;
        CustomModelRuntime.setStudioOverride(selectedUnitId, cd);
        partList.repaint();
        refreshUnitListKeepSelection();
    }

    /** 新增一个默认立方体装甲部件。 */
    private void onAddPart() {
        ModelStudioSpec.CustomModelDef cd = ensureCustomDef(selectedUnitId);
        ModelStudioSpec.PartSpec np = new ModelStudioSpec.PartSpec(
            "新部件" + (cd.parts.size() + 1), "block", "body", 0, 0, 6, 8, 10, 4, "STEEL");
        np.teamWeight = 0.5;
        cd.parts.add(np);
        CustomModelRuntime.setStudioOverride(selectedUnitId, cd);
        syncPanelsFromSelection();
        partList.setSelectedIndex(cd.parts.size() - 1);
        refreshUnitListKeepSelection();
    }

    /** 复制当前选中部件并略微错开 X 位置以便区分。 */
    private void onDupPart() {
        ModelStudioSpec.PartSpec ps = getSelectedPart();
        ModelStudioSpec.CustomModelDef cd = workCustom.get(selectedUnitId);
        if (ps == null || cd == null) return;
        ModelStudioSpec.PartSpec copy = new ModelStudioSpec.PartSpec(ps);
        copy.name = ps.name + "_副本";
        copy.x += 2.0;
        cd.parts.add(copy);
        CustomModelRuntime.setStudioOverride(selectedUnitId, cd);
        refreshPartsList();
        partList.setSelectedIndex(cd.parts.size() - 1);
        refreshUnitListKeepSelection();
    }

    /** 删除当前选中的自定义部件。 */
    private void onDelPart() {
        ModelStudioSpec.CustomModelDef cd = workCustom.get(selectedUnitId);
        int idx = partList.getSelectedIndex();
        if (cd == null || idx < 0 || idx >= cd.parts.size()) return;
        cd.parts.remove(idx);
        CustomModelRuntime.setStudioOverride(selectedUnitId, cd);
        refreshPartsList();
        refreshUnitListKeepSelection();
    }

    /** 弹出对话框选择目标单位与参数化模板并一键生成 3D 模型。 */
    private void onNewTemplateDialog() {
        JComboBox<String> unitBox = new JComboBox<>(workModels.keySet().toArray(new String[0]));
        unitBox.setEditable(true);
        unitBox.setSelectedItem(selectedUnitId);
        JComboBox<String> tplBox = new JComboBox<>(ModelStudioSpec.TEMPLATES);
        JPanel form = new JPanel(new GridLayout(0, 2, 8, 8));
        form.add(new JLabel("目标单位 ID（可选现有或新填）:"));
        form.add(unitBox);
        form.add(new JLabel("选择生成模板:"));
        form.add(tplBox);
        int ok = JOptionPane.showConfirmDialog(this, form, "新建 / 生成 3D 单位模型", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (ok != JOptionPane.OK_OPTION) return;
        String targetId = String.valueOf(unitBox.getSelectedItem()).trim();
        if (targetId.isEmpty()) return;
        String tpl = (String) tplBox.getSelectedItem();
        ModelStudioSpec.CustomModelDef gen = ModelStudioSpec.generateTemplate(tpl, targetId);
        workCustom.put(targetId, gen);
        CustomModelRuntime.setStudioOverride(targetId, gen);
        refreshUnitListInternal(targetId);
        selectUnit(targetId);
    }

    /** 将所选军工模板直接套用至当前选中单位。 */
    private void onApplyTemplateToCurrent() {
        String tpl = (String) JOptionPane.showInputDialog(this,
            "选择要套用到「" + selectedUnitId + "」的军工模板:",
            "套用模板", JOptionPane.PLAIN_MESSAGE, null, ModelStudioSpec.TEMPLATES, ModelStudioSpec.TEMPLATES[0]);
        if (tpl == null) return;
        ModelStudioSpec.CustomModelDef gen = ModelStudioSpec.generateTemplate(tpl, selectedUnitId);
        workCustom.put(selectedUnitId, gen);
        CustomModelRuntime.setStudioOverride(selectedUnitId, gen);
        syncPanelsFromSelection();
        refreshUnitListKeepSelection();
    }

    /** 通过文件选择器导入外部 Wavefront {@code .obj} 文件作为模型部件。 */
    private void onImportObjPart(boolean replaceBase) {
        JFileChooser fc = new JFileChooser(runtimeDir.toFile());
        fc.setFileFilter(new FileNameExtensionFilter("Wavefront OBJ 模型 (*.obj)", "obj"));
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File f = fc.getSelectedFile();
        ModelStudioSpec.CustomModelDef cd = ensureCustomDef(selectedUnitId);
        if (replaceBase) cd.replaceBase = true;
        ModelStudioSpec.PartSpec ps = new ModelStudioSpec.PartSpec(f.getName(), "obj", "body", 0, 0, 0, 10, 10, 10, "STEEL");
        ps.objFile = f.getAbsolutePath();
        ps.teamWeight = 0.4;
        cd.parts.add(ps);
        CustomModelRuntime.setStudioOverride(selectedUnitId, cd);
        syncPanelsFromSelection();
        partList.setSelectedIndex(cd.parts.size() - 1);
        refreshUnitListKeepSelection();
    }

    /** 将选中挂点的字段回填到挂点编辑表单。 */
    private void loadPieceIntoEditor() {
        ModelStudioSpec.ModelsTxtEntry me = workModels.get(selectedUnitId);
        int idx = pieceList.getSelectedIndex();
        boolean en = (me != null && idx >= 0 && idx < me.pieces.size());
        for (JComponent c : new JComponent[]{ pcTypeBox, pcSpriteField, pcLegField, pcXField, pcYField, pcIdxField, pcRotField, pcScaleField, pcArmField, pcHipXField, pcHipYField }) {
            c.setEnabled(en);
        }
        if (!en) return;
        ModelStudioSpec.PieceEntry pe = me.pieces.get(idx);
        boolean prev = updatingUI;
        updatingUI = true;
        try {
            pcTypeBox.setSelectedItem(pe.type);
            pcSpriteField.setText(pe.sprite);
            pcXField.setText(pe.x); pcYField.setText(pe.y);
            pcIdxField.setText(pe.index); pcRotField.setText(pe.rot);
            pcScaleField.setText(pe.scale); pcLegField.setText(pe.legSprite);
            pcArmField.setText(pe.armIndex); pcHipXField.setText(pe.hipX); pcHipYField.setText(pe.hipY);
        } finally {
            updatingUI = prev;
        }
    }

    /** 将挂点表单改动写回并实时重建原版 {@code Models$Rig}。 */
    private void applyPieceEditor() {
        if (updatingUI) return;
        ModelStudioSpec.ModelsTxtEntry me = workModels.get(selectedUnitId);
        int idx = pieceList.getSelectedIndex();
        if (me == null || idx < 0 || idx >= me.pieces.size()) return;
        ModelStudioSpec.PieceEntry pe = me.pieces.get(idx);
        pe.type = (String) pcTypeBox.getSelectedItem();
        pe.sprite = pcSpriteField.getText().trim();
        pe.x = pcXField.getText().trim(); pe.y = pcYField.getText().trim();
        pe.index = pcIdxField.getText().trim(); pe.rot = pcRotField.getText().trim();
        pe.scale = pcScaleField.getText().trim(); pe.legSprite = pcLegField.getText().trim();
        pe.armIndex = pcArmField.getText().trim(); pe.hipX = pcHipXField.getText().trim(); pe.hipY = pcHipYField.getText().trim();
        viewport.reloadRig(selectedUnitId, me);
        pieceList.repaint();
        refreshUnitListKeepSelection();
    }

    // =========================================================================
    // 导出、差异对比与同步至 RW3D-1.4.11 项目
    // =========================================================================

    /** 导出当前 3D 视口透明背景 PNG 图片。 */
    private void onExportPng() {
        JFileChooser fc = new JFileChooser(studioRoot.toFile());
        fc.setSelectedFile(new File(selectedUnitId + "_preview.png"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            viewport.capturePng(fc.getSelectedFile().toPath(), true);
            JOptionPane.showMessageDialog(this, "已导出 3D 透明背景 PNG:\n" + fc.getSelectedFile().getAbsolutePath());
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "导出失败: " + ex.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
        }
    }

    /** 将当前自定义模型导出为 Wavefront {@code .obj}（可直出到 RWX 的 {@code mods/rw3d_models/}）。 */
    private void onExportObj(boolean toRwx) {
        ModelStudioSpec.CustomModelDef cd = workCustom.get(selectedUnitId);
        if (cd == null || cd.parts.isEmpty()) {
            JOptionPane.showMessageDialog(this, "当前单位尚未启用或没有自定义 3D 部件。请先在「3D 部件拼装/生成」中添加部件或套用模板。");
            return;
        }
        Path out;
        if (toRwx) {
            out = rw3dRoot.getParent().resolve("RWX").resolve("mods").resolve("rw3d_models").resolve(selectedUnitId + ".obj");
        } else {
            JFileChooser fc = new JFileChooser(studioRoot.toFile());
            fc.setSelectedFile(new File(selectedUnitId + ".obj"));
            if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
            out = fc.getSelectedFile().toPath();
        }
        try {
            ObjMeshLoader.exportObj(cd, customModelsDir, out, true);
            JOptionPane.showMessageDialog(this, "已导出 Wavefront .obj (Y-up):\n" + out);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "导出 .obj 失败: " + ex.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
        }
    }

    /** 放弃当前单位的全部未同步改动，恢复至上次磁盘基线状态。 */
    private void onRevertCurrent() {
        ModelStudioSpec.ModelsTxtEntry orig = origModels.get(selectedUnitId);
        if (orig != null) {
            ModelStudioSpec.ModelsTxtEntry copy = new ModelStudioSpec.ModelsTxtEntry(orig);
            workModels.put(selectedUnitId, copy);
            viewport.reloadRig(selectedUnitId, copy);
        }
        ModelStudioSpec.CustomModelDef oc = origCustom.get(selectedUnitId);
        if (oc != null) {
            ModelStudioSpec.CustomModelDef copy = new ModelStudioSpec.CustomModelDef(oc);
            workCustom.put(selectedUnitId, copy);
            CustomModelRuntime.setStudioOverride(selectedUnitId, copy);
        } else {
            workCustom.remove(selectedUnitId);
            CustomModelRuntime.setStudioOverride(selectedUnitId, null);
        }
        syncPanelsFromSelection();
        refreshUnitListKeepSelection();
    }

    /** 汇总所有待同步的 {@code models.txt} 与 {@code custom_models} 改动说明。 */
    private List<String> collectChanges() {
        List<String> changes = new ArrayList<>();
        for (String id : workModels.keySet()) {
            if (!Objects.equals(origModels.get(id), workModels.get(id))) {
                changes.add("[models.txt] 修改: " + id);
            }
        }
        Set<String> allC = new TreeSet<>(origCustom.keySet());
        allC.addAll(workCustom.keySet());
        for (String id : allC) {
            ModelStudioSpec.CustomModelDef o = origCustom.get(id);
            ModelStudioSpec.CustomModelDef w = workCustom.get(id);
            if (o == null && w != null) changes.add("[custom_models] 新增: " + id + ".json (" + w.parts.size() + " 部件)");
            else if (o != null && w == null) changes.add("[custom_models] 删除: " + id + ".json");
            else if (!Objects.equals(o, w)) changes.add("[custom_models] 修改: " + id + ".json (" + w.parts.size() + " 部件)");
        }
        return changes;
    }

    /** 弹窗展示全部待同步修改条目。 */
    private void onShowDiffDialog() {
        List<String> changes = collectChanges();
        String msg = changes.isEmpty() ? "当前没有未同步的修改。" : String.join("\n", changes);
        JOptionPane.showMessageDialog(this, msg, "待同步修改清单", JOptionPane.INFORMATION_MESSAGE);
    }

    /** 二次确认后将编辑结果同步回 {@code RW3D-1.4.11} 并生成自定义启动脚本。 */
    private void onSyncToProject() {
        List<String> changes = collectChanges();
        StringBuilder summary = new StringBuilder();
        summary.append("即将同步以下改动到 ").append(rw3dRoot).append(" :\n\n");
        if (changes.isEmpty()) {
            summary.append("（无 models.txt 或 custom_models 变更；仍将确保运行时补丁与启动脚本为最新）\n");
        } else {
            for (String c : changes) summary.append("  • ").append(c).append('\n');
        }
        summary.append("\n同步步骤：\n");
        summary.append("  1. 首次自动备份 runtime\\models.txt -> models.txt.bak\n");
        summary.append("  2. 写入 runtime\\models.txt 与 runtime\\custom_models\\*.json\n");
        summary.append("  3. 生成 custom_classes\\Models.class（不修改原始 runtime\\classes\\Models.class）并拷贝运行时类\n");
        summary.append("  4. 生成启动脚本 启动自定义模型版.bat（绕过 Start.exe SHA-256 覆盖）\n\n");
        summary.append("是否确认同步？");

        int ok = JOptionPane.showConfirmDialog(this, summary.toString(), "确认同步到 RW3D-1.4.11", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (ok != JOptionPane.YES_OPTION) return;

        try {
            syncToProjectInternal();
            int launch = JOptionPane.showConfirmDialog(this,
                "同步完成！\n请使用 RW3D-1.4.11\\启动自定义模型版.bat 启动游戏以加载修改（原版 Start.exe 仍保持完整未改动）。\n\n是否立即启动游戏验证？",
                "同步成功", JOptionPane.YES_NO_OPTION, JOptionPane.INFORMATION_MESSAGE);
            if (launch == JOptionPane.YES_OPTION) {
                new ProcessBuilder("cmd", "/c", "start", "", rw3dRoot.resolve("启动自定义模型版.bat").toString())
                    .directory(rw3dRoot.toFile()).start();
            }
        } catch (Exception ex) {
            ex.printStackTrace();
            JOptionPane.showMessageDialog(this, "同步失败: " + ex.getMessage(), "错误", JOptionPane.ERROR_MESSAGE);
        }
    }

    /** 执行实际的备份、写盘、补丁生成与启动脚本输出操作。 */
    private void syncToProjectInternal() throws IOException {
        // 1. 首次备份并更新 models.txt
        Path bak = runtimeDir.resolve("models.txt.bak");
        if (!Files.exists(bak)) Files.copy(modelsTxtPath, bak);
        ModelStudioSpec.writeModelsTxt(modelsTxtPath, workModels);

        // 2. 写入 custom_models/*.json 并同步拷贝外部引用的 .obj 文件
        Files.createDirectories(customModelsDir);
        for (String oldId : origCustom.keySet()) {
            if (!workCustom.containsKey(oldId)) {
                Files.deleteIfExists(customModelsDir.resolve(oldId + ".json"));
            }
        }
        for (ModelStudioSpec.CustomModelDef cd : workCustom.values()) {
            for (ModelStudioSpec.PartSpec ps : cd.parts) {
                if ("obj".equals(ps.type) && ps.objFile != null && !ps.objFile.isEmpty()) {
                    Path src = Path.of(ps.objFile);
                    if (src.isAbsolute() && Files.isRegularFile(src)) {
                        Path dst = customModelsDir.resolve(cd.unitId + "_" + src.getFileName().toString());
                        if (!src.toAbsolutePath().normalize().equals(dst.toAbsolutePath().normalize())) {
                            Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
                        }
                        ps.objFile = dst.getFileName().toString();
                    }
                }
            }
            cd.save(customModelsDir.resolve(cd.unitId + ".json"));
        }

        // 3. 在 custom_classes/ 下生成补丁版 Models.class 并拷贝运行时依赖类
        Files.createDirectories(customClassesDir);
        Path origModelsClass = runtimeDir.resolve("classes").resolve("Models.class");
        Path patchedModelsClass = customClassesDir.resolve("Models.class");
        if (Files.exists(patchedModelsClass)) Files.delete(patchedModelsClass);
        ModelsClassPatcher.patch(origModelsClass, patchedModelsClass);

        Path classesDir = studioRoot.resolve("target").resolve("classes");
        if (!Files.isDirectory(classesDir)) {
            classesDir = studioRoot.resolve("bin");
        }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(classesDir, "*.class")) {
            for (Path p : ds) {
                String name = p.getFileName().toString();
                if (name.startsWith("CustomModelRuntime") || name.startsWith("ModelStudioSpec") || name.startsWith("ObjMeshLoader")) {
                    Files.copy(p, customClassesDir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }

        // 4. 生成与原版 Start.exe 一致 G1GC 参数的自定义启动脚本（custom_classes 置于类路径最前）
        String bat = "@echo off\r\n"
            + "cd /d \"%~dp0runtime\"\r\n"
            + "\"..\\engine\\jvm64\\bin\\java.exe\" -Xmx1800M -XX:+UseG1GC -XX:MaxGCPauseMillis=35 "
            + "-XX:+ExplicitGCInvokesConcurrent -XX:G1PeriodicGCInterval=45000 "
            + "-XX:MinHeapFreeRatio=15 -XX:MaxHeapFreeRatio=35 -XX:SoftRefLRUPolicyMSPerMB=250 "
            + "-Dfile.encoding=UTF-8 -Djava.library.path=..\\engine "
            + "-cp \"..\\custom_classes;classes;..\\engine\\game-lib.jar;..\\engine\\libs\\*\" Online\r\n";
        Files.writeString(rw3dRoot.resolve("启动自定义模型版.bat"), bat, StandardCharsets.UTF_8);

        // 同步成功后刷新基线快照
        origModels = new LinkedHashMap<>();
        for (Map.Entry<String, ModelStudioSpec.ModelsTxtEntry> e : workModels.entrySet()) {
            origModels.put(e.getKey(), new ModelStudioSpec.ModelsTxtEntry(e.getValue()));
        }
        origCustom.clear();
        for (Map.Entry<String, ModelStudioSpec.CustomModelDef> e : workCustom.entrySet()) {
            origCustom.put(e.getKey(), new ModelStudioSpec.CustomModelDef(e.getValue()));
        }
        refreshUnitListKeepSelection();
    }

    /** 刷新底部状态栏中的单位统计、渲染模式、相机角度、FPS 与待同步计数。 */
    private void updateStatusBar() {
        if (viewport == null || statusLabel == null) return;
        ModelStudioSpec.ModelsTxtEntry me = workModels.get(selectedUnitId);
        ModelStudioSpec.CustomModelDef cd = workCustom.get(selectedUnitId);
        int pieces = me == null ? 0 : me.pieces.size();
        int parts = cd == null ? 0 : cd.parts.size();
        int dirty = collectChanges().size();
        statusLabel.setText(String.format(Locale.ROOT,
            "单位: %s | 挂点: %d | 自定义部件: %d | %s | 视角: %.0f°/%.0f° 缩放:%.0f | FPS: %d | 待同步: %d",
            selectedUnitId, pieces, parts, viewport.lastRenderNote,
            viewport.camYaw, viewport.camPitch, viewport.camSpan, viewport.currentFps, dirty));
    }

    // =========================================================================
    // Swing 表单构建辅助方法
    // =========================================================================

    /** 创建带标题边框的垂直分组容器面板（自动跟随 FlatLaf 当前主题配色）。 */
    private static JPanel groupPanel(String title) {
        JPanel p = new JPanel();
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createTitledBorder(title),
            new EmptyBorder(6, 8, 8, 8)
        ));
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        return p;
    }

    /** 向分组面板追加一行“左标签 + 右控件”布局。 */
    private static void addRow(JPanel parent, String label, JComponent comp) {
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setBorder(new EmptyBorder(2, 0, 2, 0));
        JLabel l = new JLabel(label);
        l.setPreferredSize(new Dimension(96, 24));
        row.add(l, BorderLayout.WEST);
        row.add(comp, BorderLayout.CENTER);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));
        parent.add(row);
    }

    /** 创建带三位小数格式化器的浮点微调框。 */
    private static JSpinner doubleSpin(double val, double min, double max, double step) {
        JSpinner sp = new JSpinner(new SpinnerNumberModel(val, min, max, step));
        sp.setEditor(new JSpinner.NumberEditor(sp, "0.###"));
        return sp;
    }

    /** 为文本框挂载内容变更实时回调。 */
    private static void addDocHook(JTextField tf, Runnable r) {
        tf.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { r.run(); }
            public void removeUpdate(DocumentEvent e) { r.run(); }
            public void changedUpdate(DocumentEvent e) { r.run(); }
        });
    }

    /** 安全解析浮点文本，失败时返回默认值。 */
    private static double parseDouble(String s, double def) {
        try { return Double.parseDouble(s.trim()); } catch (Exception e) { return def; }
    }

    /** 将浮点数值格式化为简洁字符串。 */
    private static String formatNum(double v) {
        double r = Math.rint(v * 1000.0) / 1000.0;
        return r == (long) r ? Long.toString((long) r) : Double.toString(r);
    }

    // =========================================================================
    // 程序入口与自动化自测模式（--self-test <输出目录>）
    // =========================================================================

    /**
     * 程序主入口：初始化 FlatLaf 主题后在 Swing EDT 上创建主窗口。
     * 若从 IntelliJ IDEA 默认工作目录直接运行（未找到 {@code models.txt}），
     * 会自动切换至 {@code RW3D-1.4.11/runtime} 并补齐 {@code java.library.path} 重启自身。
     *
     * @param args 可选参数 {@code --self-test <目录>} 用于自动化渲染截图自检
     */
    public static void main(String[] args) {
        // 开启 RW3D 原生 CompositeMesh VBO 预览模式（避免退回低速旧式显示列表，并激活 LOD 切换）
        System.setProperty("review.batch", "true");
        maybeRelaunchInRw3dRuntime(args);
        String selfTestDir = null;
        for (int i = 0; i + 1 < args.length; i++) {
            if ("--self-test".equals(args[i])) selfTestDir = args[i + 1];
        }
        final String testOut = selfTestDir;
        setupFlatLafDefaults();

        SwingUtilities.invokeLater(() -> {
            try {
                ModelStudioApp app = new ModelStudioApp();
                app.setVisible(true);
                app.viewport.startLoop();
                if (testOut != null) {
                    System.out.println("SELF-TEST LAF=" + UIManager.getLookAndFeel().getName());
                    runSelfTest(app, Path.of(testOut));
                }
            } catch (Throwable t) {
                t.printStackTrace();
                System.exit(2);
            }
        });
    }

    /**
     * 自动探测 {@code RW3D-1.4.11/runtime} 工作目录并在需要时重新拉起子进程。
     * 这样在 IntelliJ IDEA 中直接点击 {@code main()} 旁边的绿色运行按钮即可正常工作，
     * 无需手动配置工作目录与 {@code -Djava.library.path}。
     *
     * @param args 原始命令行参数
     */
    private static void maybeRelaunchInRw3dRuntime(String[] args) {
        if (Files.isRegularFile(Path.of("models.txt")) || Boolean.getBoolean("studio.relaunched")) {
            return;
        }
        List<Path> candidates = new ArrayList<>();
        candidates.add(Path.of("..", "..", "RW3D-1.4.11", "runtime").toAbsolutePath().normalize());
        try {
            Path loc = Path.of(ModelStudioApp.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (Files.isRegularFile(loc) && loc.getParent() != null) loc = loc.getParent();
            if (loc.getFileName() != null && "classes".equalsIgnoreCase(loc.getFileName().toString())
                && loc.getParent() != null && loc.getParent().getFileName() != null
                && "target".equalsIgnoreCase(loc.getParent().getFileName().toString())) {
                Path studio = loc.getParent().getParent();
                if (studio != null) {
                    candidates.add(studio.resolve("..").resolve("..").resolve("RW3D-1.4.11").resolve("runtime").normalize());
                }
            } else if (loc.getParent() != null && loc.getParent().getParent() != null) {
                candidates.add(loc.getParent().getParent().resolve("..").resolve("..").resolve("RW3D-1.4.11").resolve("runtime").normalize());
            }
        } catch (Exception ignored) {}

        Path targetRuntime = null;
        for (Path c : candidates) {
            if (Files.isRegularFile(c.resolve("models.txt"))) {
                targetRuntime = c;
                break;
            }
        }
        if (targetRuntime == null) return;

        Path rw3dRoot = targetRuntime.getParent();
        Path javaBin = Path.of(System.getProperty("java.home"), "bin", "java.exe");
        if (!Files.isRegularFile(javaBin)) {
            javaBin = Path.of(System.getProperty("java.home"), "bin", "java");
        }
        // 将类路径中的相对路径转换为绝对路径，避免子进程切换工作目录后找不到类
        String rawCp = System.getProperty("java.class.path", "");
        StringBuilder absCp = new StringBuilder();
        for (String entry : rawCp.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
            if (entry.isEmpty()) continue;
            if (absCp.length() > 0) absCp.append(File.pathSeparator);
            absCp.append(Path.of(entry).toAbsolutePath().normalize().toString());
        }

        List<String> cmd = new ArrayList<>();
        cmd.add(javaBin.toString());
        cmd.add("-Dstudio.relaunched=true");
        cmd.add("-Dreview.batch=true");
        cmd.add("-Dsun.java2d.uiScale=1.0");
        cmd.add("-Dfile.encoding=UTF-8");
        cmd.add("-Djava.library.path=" + rw3dRoot.resolve("engine").toAbsolutePath().normalize());
        cmd.add("-cp");
        cmd.add(absCp.toString());
        cmd.add("ModelStudioApp");
        Collections.addAll(cmd, args);
        try {
            int code = new ProcessBuilder(cmd)
                .directory(targetRuntime.toFile())
                .inheritIO()
                .start()
                .waitFor();
            System.exit(code);
        } catch (Exception ex) {
            System.err.println("自动切换工作目录至 " + targetRuntime + " 失败: " + ex.getMessage());
        }
    }

    /** 自动化渲染自测：依次抓取原版单位、UEE 建筑与参数化生成模板并保存为 PNG 后退出。 */
    private static void runSelfTest(ModelStudioApp app, Path outDir) {
        new javax.swing.Timer(900, null) {
            int step = 0;
            final String[] units = { "tank", "heavytank", "experimentalspider", "battleship", "sc_hq", "tank_gen" };
            {
                addActionListener(e -> {
                    try {
                        if (!app.viewport.isGlReady()) {
                            if (step > 8) {
                                System.err.println("SELF-TEST FAIL: GL 初始化超时: " + app.viewport.getGlError());
                                System.exit(3);
                            }
                            step++;
                            return;
                        }
                        if (step == 0) {
                            Files.createDirectories(outDir);
                            app.viewport.autoSpin = false;
                        }
                        if (step < units.length) {
                            String u = units[step];
                            if ("tank_gen".equals(u)) {
                                ModelStudioSpec.CustomModelDef gen = ModelStudioSpec.generateTemplate("重型主战坦克", "tank");
                                app.workCustom.put("tank", gen);
                                CustomModelRuntime.setStudioOverride("tank", gen);
                                app.selectUnit("tank");
                                app.viewport.camYaw = -132.0;
                                app.viewport.camPitch = 58.0;
                                app.viewport.camSpan = 56.0;
                                CustomModelRuntime.studioTurretYaw = 28.0;
                            } else {
                                CustomModelRuntime.clearStudioOverrides();
                                app.selectUnit(u);
                            }
                            Path png = outDir.resolve(u + ".png");
                            app.viewport.capturePng(png, false);
                            System.out.println("SELF-TEST CAPTURED " + png + " (" + Files.size(png) + " B) note=" + app.viewport.lastRenderNote);
                            step++;
                        } else {
                            stop();
                            app.viewport.stopLoop();
                            app.dispose();
                            System.out.println("SELF-TEST OK");
                            System.exit(0);
                        }
                    } catch (Throwable t) {
                        t.printStackTrace();
                        System.exit(4);
                    }
                });
                start();
            }
        };
    }
}
