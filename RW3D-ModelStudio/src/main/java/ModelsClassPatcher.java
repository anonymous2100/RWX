import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * 零依赖 JVM ClassFile 二进制补丁器。
 *
 * <p>在不改动原始 {@code RW3D-1.4.11/runtime/classes/Models.class} 的前提下，
 * 读取原类字节码并输出补丁版至 {@code custom_classes/Models.class}：</p>
 * <ul>
 *   <li>将原 {@code Models.assemble(Models$Rig, am, double, double, boolean, int)} 重命名为 {@code assemble$orig}；</li>
 *   <li>新增同签名的 {@code static assemble(...)} 方法，使用 13 字节无分支指令直接转发至 {@code CustomModelRuntime.dispatch(...)}。</li>
 * </ul>
 * <p>由于新增包装方法无跳转分支，Java 13（ClassFile 版本 57）无需附加 {@code StackMapTable} 属性即可通过严格字节码校验。</p>
 */
public final class ModelsClassPatcher {

    /** 被拦截的目标方法名。 */
    private static final String TARGET_NAME = "assemble";
    /** 重命名后的原始方法名（供运行时回退调用）。 */
    private static final String ORIG_NAME = "assemble$orig";
    /** 目标方法 JVM 签名描述符。 */
    private static final String TARGET_DESC = "(LModels$Rig;Lcom/corrodinggames/rts/game/units/am;DDZI)V";
    /** 转发目标运行时类名。 */
    private static final String HOOK_CLASS = "CustomModelRuntime";
    /** 转发目标静态方法名。 */
    private static final String HOOK_METHOD = "dispatch";

    /** 禁止实例化工具类。 */
    private ModelsClassPatcher() {}

    /**
     * 对输入 {@code Models.class} 施加字节码转发补丁并写出至目标路径。
     *
     * @param inputClass  原始 {@code Models.class} 文件路径
     * @param outputClass 输出补丁版 {@code Models.class} 文件路径
     * @throws IOException 读写失败、常量池异常或类已打补丁时抛出
     */
    public static void patch(Path inputClass, Path outputClass) throws IOException {
        byte[] raw = Files.readAllBytes(inputClass);
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(raw));

        // 1. 校验魔数并读取主次版本号
        int magic = in.readInt();
        if (magic != 0xCAFEBABE) {
            throw new IOException("无效的 Class 文件魔数: " + Integer.toHexString(magic));
        }
        int minor = in.readUnsignedShort();
        int major = in.readUnsignedShort();

        // 2. 解析常量池（下标从 1 开始，long/double 占用两个槽位）
        int cpCount = in.readUnsignedShort();
        List<byte[]> cpEntries = new ArrayList<>();
        Map<Integer, String> utf8Map = new HashMap<>();
        cpEntries.add(null);

        for (int i = 1; i < cpCount; i++) {
            int tag = in.readUnsignedByte();
            ByteArrayOutputStream entry = new ByteArrayOutputStream();
            DataOutputStream ed = new DataOutputStream(entry);
            ed.writeByte(tag);
            boolean twoSlot = false;
            switch (tag) {
                case 1: { // CONSTANT_Utf8
                    int len = in.readUnsignedShort();
                    byte[] b = new byte[len];
                    in.readFully(b);
                    ed.writeShort(len);
                    ed.write(b);
                    utf8Map.put(i, new String(b, StandardCharsets.UTF_8));
                    break;
                }
                case 3: case 4: case 9: case 10: case 11: case 12: case 17: case 18: {
                    byte[] b = new byte[4];
                    in.readFully(b);
                    ed.write(b);
                    break;
                }
                case 5: case 6: { // Long / Double 占用两个常量池槽位
                    byte[] b = new byte[8];
                    in.readFully(b);
                    ed.write(b);
                    twoSlot = true;
                    break;
                }
                case 7: case 8: case 16: case 19: case 20: {
                    byte[] b = new byte[2];
                    in.readFully(b);
                    ed.write(b);
                    break;
                }
                case 15: { // MethodHandle
                    byte[] b = new byte[3];
                    in.readFully(b);
                    ed.write(b);
                    break;
                }
                default:
                    throw new IOException("未知常量池标记: " + tag + "（索引 " + i + "）");
            }
            cpEntries.add(entry.toByteArray());
            if (twoSlot) {
                cpEntries.add(null);
                i++;
            }
        }

        // 3. 读取类访问标志、自身类/父类与接口表
        int accessFlags = in.readUnsignedShort();
        int thisClass = in.readUnsignedShort();
        int superClass = in.readUnsignedShort();

        int ifCount = in.readUnsignedShort();
        int[] interfaces = new int[ifCount];
        for (int i = 0; i < ifCount; i++) interfaces[i] = in.readUnsignedShort();

        // 原样保留字段表
        byte[] fieldsBytes = readMembers(in);

        // 4. 解析方法表并定位目标 assemble(...) 方法
        int methodCount = in.readUnsignedShort();
        List<Member> methods = new ArrayList<>(methodCount + 1);
        int targetIdx = -1;
        int targetNameIdx = -1;
        int targetDescIdx = -1;

        for (int i = 0; i < methodCount; i++) {
            Member m = readSingleMember(in);
            String mName = utf8Map.get(m.nameIndex);
            String mDesc = utf8Map.get(m.descIndex);
            if (TARGET_NAME.equals(mName) && TARGET_DESC.equals(mDesc)) {
                targetIdx = i;
                targetNameIdx = m.nameIndex;
                targetDescIdx = m.descIndex;
            } else if (ORIG_NAME.equals(mName) && TARGET_DESC.equals(mDesc)) {
                throw new IOException("Models.class 已包含 " + ORIG_NAME + "，请勿重复打补丁");
            }
            methods.add(m);
        }
        if (targetIdx < 0) {
            throw new IOException("未在 Models.class 中找到目标方法: " + TARGET_NAME + TARGET_DESC);
        }

        // 原样保留类级属性表
        byte[] classAttrsBytes = readAttributes(in);

        // 5. 追加所需常量池条目（新方法名、转发类/方法引用）
        int origNameIdx = addUtf8(cpEntries, utf8Map, ORIG_NAME);
        int hookClassNameIdx = addUtf8(cpEntries, utf8Map, HOOK_CLASS);
        int hookMethodNameIdx = addUtf8(cpEntries, utf8Map, HOOK_METHOD);
        int codeAttrNameIdx = findOrAddUtf8(cpEntries, utf8Map, "Code");
        int hookClassIdx = addU2Entry(cpEntries, 7, hookClassNameIdx);                 // CONSTANT_Class
        int hookNatIdx = addU4Entry(cpEntries, 12, hookMethodNameIdx, targetDescIdx);  // CONSTANT_NameAndType
        int hookMethodRefIdx = addU4Entry(cpEntries, 10, hookClassIdx, hookNatIdx);    // CONSTANT_Methodref

        // 6. 将原方法重命名为 assemble$orig
        methods.get(targetIdx).nameIndex = origNameIdx;

        // 7. 构造 13 字节转发方法字节码：
        // 局部变量槽位：0=rig(ref), 1=unit(ref), 2..3=yaw(double), 4..5=time(double), 6=preview(boolean), 7=finish(int)
        byte[] bytecode = new byte[] {
            (byte) 0x2A,       // aload_0
            (byte) 0x2B,       // aload_1
            (byte) 0x28,       // dload_2
            (byte) 0x18, 0x04, // dload 4
            (byte) 0x15, 0x06, // iload 6
            (byte) 0x15, 0x07, // iload 7
            (byte) 0xB8, (byte) ((hookMethodRefIdx >> 8) & 0xFF), (byte) (hookMethodRefIdx & 0xFF), // invokestatic
            (byte) 0xB1        // return
        };
        ByteArrayOutputStream codeBuf = new ByteArrayOutputStream();
        DataOutputStream cd = new DataOutputStream(codeBuf);
        cd.writeShort(8); // max_stack（正好 8 个栈槽）
        cd.writeShort(8); // max_locals（共 8 个局部变量槽）
        cd.writeInt(bytecode.length);
        cd.write(bytecode);
        cd.writeShort(0); // exception_table_length
        cd.writeShort(0); // attributes_count

        Member wrapper = new Member();
        wrapper.accessFlags = 0x0008; // ACC_STATIC（包级私有，与原方法可见性一致）
        wrapper.nameIndex = targetNameIdx;
        wrapper.descIndex = targetDescIdx;
        wrapper.attrNameIndices = new int[] { codeAttrNameIdx };
        wrapper.attrPayloads = new byte[][] { codeBuf.toByteArray() };
        methods.add(wrapper);

        // 8. 写出修改后的完整 ClassFile 字节流
        if (outputClass.getParent() != null) Files.createDirectories(outputClass.getParent());
        ByteArrayOutputStream outBuf = new ByteArrayOutputStream(raw.length + 256);
        DataOutputStream out = new DataOutputStream(outBuf);
        out.writeInt(0xCAFEBABE);
        out.writeShort(minor);
        out.writeShort(major);
        out.writeShort(cpEntries.size());
        for (int i = 1; i < cpEntries.size(); i++) {
            byte[] e = cpEntries.get(i);
            if (e != null) out.write(e);
        }
        out.writeShort(accessFlags);
        out.writeShort(thisClass);
        out.writeShort(superClass);
        out.writeShort(interfaces.length);
        for (int iface : interfaces) out.writeShort(iface);
        out.write(fieldsBytes);
        out.writeShort(methods.size());
        for (Member m : methods) {
            out.writeShort(m.accessFlags);
            out.writeShort(m.nameIndex);
            out.writeShort(m.descIndex);
            out.writeShort(m.attrNameIndices.length);
            for (int a = 0; a < m.attrNameIndices.length; a++) {
                out.writeShort(m.attrNameIndices[a]);
                out.writeInt(m.attrPayloads[a].length);
                out.write(m.attrPayloads[a]);
            }
        }
        out.write(classAttrsBytes);
        Files.write(outputClass, outBuf.toByteArray());
    }

    /** 字段或方法结构体的原始内存表示。 */
    private static final class Member {
        int accessFlags, nameIndex, descIndex;
        int[] attrNameIndices;
        byte[][] attrPayloads;
    }

    /** 读取单个字段或方法条目及其全部属性。 */
    private static Member readSingleMember(DataInputStream in) throws IOException {
        Member m = new Member();
        m.accessFlags = in.readUnsignedShort();
        m.nameIndex = in.readUnsignedShort();
        m.descIndex = in.readUnsignedShort();
        int ac = in.readUnsignedShort();
        m.attrNameIndices = new int[ac];
        m.attrPayloads = new byte[ac][];
        for (int i = 0; i < ac; i++) {
            m.attrNameIndices[i] = in.readUnsignedShort();
            int len = in.readInt();
            byte[] b = new byte[len];
            in.readFully(b);
            m.attrPayloads[i] = b;
        }
        return m;
    }

    /** 原样读取并缓存整个字段表字节块。 */
    private static byte[] readMembers(DataInputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(bos);
        int count = in.readUnsignedShort();
        dos.writeShort(count);
        for (int i = 0; i < count; i++) {
            Member m = readSingleMember(in);
            dos.writeShort(m.accessFlags);
            dos.writeShort(m.nameIndex);
            dos.writeShort(m.descIndex);
            dos.writeShort(m.attrNameIndices.length);
            for (int a = 0; a < m.attrNameIndices.length; a++) {
                dos.writeShort(m.attrNameIndices[a]);
                dos.writeInt(m.attrPayloads[a].length);
                dos.write(m.attrPayloads[a]);
            }
        }
        return bos.toByteArray();
    }

    /** 原样读取并缓存属性表字节块。 */
    private static byte[] readAttributes(DataInputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(bos);
        int count = in.readUnsignedShort();
        dos.writeShort(count);
        for (int i = 0; i < count; i++) {
            dos.writeShort(in.readUnsignedShort());
            int len = in.readInt();
            dos.writeInt(len);
            byte[] b = new byte[len];
            in.readFully(b);
            dos.write(b);
        }
        return bos.toByteArray();
    }

    /** 若常量池中已存在相同 UTF-8 字符串则复用其索引，否则新增。 */
    private static int findOrAddUtf8(List<byte[]> cp, Map<Integer, String> utf8Map, String value) throws IOException {
        for (Map.Entry<Integer, String> e : utf8Map.entrySet()) {
            if (value.equals(e.getValue())) return e.getKey();
        }
        return addUtf8(cp, utf8Map, value);
    }

    /** 向常量池末尾追加新的 UTF-8 项并返回索引。 */
    private static int addUtf8(List<byte[]> cp, Map<Integer, String> utf8Map, String value) throws IOException {
        byte[] b = value.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream bos = new ByteArrayOutputStream(3 + b.length);
        DataOutputStream dos = new DataOutputStream(bos);
        dos.writeByte(1);
        dos.writeShort(b.length);
        dos.write(b);
        int idx = cp.size();
        cp.add(bos.toByteArray());
        utf8Map.put(idx, value);
        return idx;
    }

    /** 向常量池末尾追加带 2 字节索引载荷的项（如 CONSTANT_Class）。 */
    private static int addU2Entry(List<byte[]> cp, int tag, int u2) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(3);
        DataOutputStream dos = new DataOutputStream(bos);
        dos.writeByte(tag);
        dos.writeShort(u2);
        int idx = cp.size();
        cp.add(bos.toByteArray());
        return idx;
    }

    /** 向常量池末尾追加带两个 2 字节索引载荷的项（如 CONSTANT_Methodref）。 */
    private static int addU4Entry(List<byte[]> cp, int tag, int u2a, int u2b) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(5);
        DataOutputStream dos = new DataOutputStream(bos);
        dos.writeByte(tag);
        dos.writeShort(u2a);
        dos.writeShort(u2b);
        int idx = cp.size();
        cp.add(bos.toByteArray());
        return idx;
    }

    /**
     * 命令行入口，便于单独测试补丁生成结果。
     *
     * @param args 参数：{@code <输入 Models.class> <输出 Models.class>}
     * @throws Exception 读写或校验失败时抛出
     */
    public static void main(String[] args) throws Exception {
        if (args.length != 2) {
            System.err.println("用法: ModelsClassPatcher <输入 Models.class> <输出 Models.class>");
            System.exit(1);
        }
        patch(Path.of(args[0]), Path.of(args[1]));
        System.out.println("已生成补丁版 Models.class -> " + args[1]);
    }
}
