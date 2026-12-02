package vorga.phazeclient.implement.features.modules.other;

import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Proxy;

/** CPU-only execution of the actual compiled queue + state adapter, intercepting the final primitive draw. */
public final class PredictionWorldCircleChecks {
    private static final String PREFIX = "vorga/phazeclient/implement/features/modules/other/";
    private static final String CAPTURE = PREFIX + "PredictionWorldCircleChecks";
    private static final String WORLD = "vorga/phazeclient/api/system/render/WorldOverlayRenderer";
    private static final String CIRCLE = "vorga/phazeclient/implement/hitrange/HitRangeCircleRenderer";
    private static final String QUEUE = PREFIX + "PredictionQueuedCircleSubject";
    private static final String ADAPTER = PREFIX + "PredictionCircleStateAdapterSubject";
    private static final String STATE_DESCRIPTOR = "(Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/entity/state/PlayerEntityRenderState;F)V";
    public static final MatrixStack PLAYER_MATRICES = new MatrixStack();
    public static Vec3d camera = new Vec3d(11.25, 64.5, -19.75);
    private static boolean recording = true, throwOnDraw;
    private static int checks, nameReads, stateCalls;
    private static Call last;

    public static void main(String[] args) throws Throwable {
        SharedConstants.createGameVersion();
        Bootstrap.initialize();
        MethodHandles.lookup().defineClass(extract(CIRCLE, ADAPTER, false));
        Class<?> queue = MethodHandles.lookup().defineClass(extract(WORLD, QUEUE, true));
        check(stateCalls == 1, "compiled queue uses exactly the state + explicit-offset adapter");
        MethodHandle invoke = MethodHandles.lookup().findStatic(queue, "queuePlayerCircle", MethodType.methodType(void.class, PlayerEntityRenderState.class));
        HitRange config = HitRange.getInstance();
        boolean oldRandom = config.randomColors.isValue();
        try {
            for (boolean random : new boolean[]{false, true}) {
                config.randomColors.setValue(random);
                for (int population : new int[]{1, 10, 50}) for (int fallback = 0; fallback < 3; fallback++) {
                    for (int i = 0; i < population; i++) {
                        PlayerEntityRenderState state = state(i, fallback);
                        Matrix4f before = new Matrix4f(PLAYER_MATRICES.peek().getPositionMatrix());
                        nameReads = 0;
                        last = null;
                        invoke.invoke(state);
                        check(last != null, "each queued player reaches the real compiled state adapter");
                        check(last.x == state.x && last.y == state.y && last.z == state.z && last.id == state.id,
                                "primitive world coordinates and entity identity remain bit-exact");
                        check(last.offset == 0, "raw feet keep explicit zero offset even for sneaking/offset render states");
                        Matrix4f expected = new Matrix4f(before).translate((float) (state.x - camera.x),
                                (float) (state.y - camera.y), (float) (state.z - camera.z));
                        check(last.matrix.equals(expected), "camera-relative matrix equals the former primitive queue call");
                        String expectedName = fallback == 0 ? "player-" + i : fallback == 1 ? "display-" + i : Integer.toString(state.id);
                        check(random ? expectedName.equals(last.name) : last.name == null,
                                "random-color name priority/hash input is unchanged; normal colors do not need a name");
                        check(nameReads == (random && fallback < 2 ? 1 : 0), "name is flattened once only when random colors use it");
                        check(PLAYER_MATRICES.peek().getPositionMatrix().equals(before), "queue restores the shared matrix stack");
                    }
                }
            }
            PlayerEntityRenderState state = state(1, 0);
            nameReads = 0;
            recording = false;
            last = null;
            invoke.invoke(state);
            check(last == null && nameReads == 0, "non-recording pass still returns before text/adapter work");
            recording = true;
            Vec3d previousCamera = camera;
            camera = null;
            invoke.invoke(state);
            check(last == null && nameReads == 0, "missing camera still returns before text/adapter work");
            camera = previousCamera;
            Matrix4f before = new Matrix4f(PLAYER_MATRICES.peek().getPositionMatrix());
            throwOnDraw = true;
            try {
                invoke.invoke(state);
                throw new AssertionError("Expected intercepted primitive draw failure");
            } catch (IllegalStateException expected) {
                check("primitive probe".equals(expected.getMessage()), "only the injected primitive failure is intercepted");
            } finally { throwOnDraw = false; }
            check(PLAYER_MATRICES.peek().getPositionMatrix().equals(before), "exceptional draw also restores the matrix stack");
        } finally { config.randomColors.setValue(oldRandom); }
        System.out.println("WorldOverlay queued HitRange adapter checks passed: " + checks + " (1/10/50 states; compiled methods; no client/GPU)");
    }

    private static PlayerEntityRenderState state(int i, int fallback) {
        PlayerEntityRenderState state = new PlayerEntityRenderState();
        state.x = 29_999_000.125 + i * .375;
        state.y = 64.0625 + i * .03125;
        state.z = -29_999_000.625 - i * .25;
        state.id = 101 + i;
        state.playerName = fallback == 0 ? text("player-" + i) : null;
        state.displayName = fallback < 2 ? text("display-" + i) : null;
        state.positionOffset = new Vec3d(0, -.125, 0);
        state.sneaking = true;
        return state;
    }

    private static Text text(String value) {
        return (Text) Proxy.newProxyInstance(Text.class.getClassLoader(), new Class<?>[]{Text.class}, (proxy, method, args) -> {
            if (method.getName().equals("getString")) { nameReads++; return value; }
            throw new AssertionError("Unexpected text access: " + method.getName());
        });
    }

    public static boolean isRecording() { return recording; }

    public static void capture(MatrixStack matrices, double x, double y, double z, int id, String name, float offset) {
        if (throwOnDraw) throw new IllegalStateException("primitive probe");
        last = new Call(new Matrix4f(matrices.peek().getPositionMatrix()), x, y, z, id, name, offset);
    }

    private record Call(Matrix4f matrix, double x, double y, double z, int id, String name, float offset) {}

    private static byte[] extract(String original, String subject, boolean queue) throws Exception {
        ClassWriter writer = new ClassWriter(0);
        try (var source = PredictionWorldCircleChecks.class.getClassLoader().getResourceAsStream(original + ".class")) {
            if (source == null) throw new AssertionError("Compiled subject missing: " + original);
            new ClassReader(source).accept(new ClassVisitor(Opcodes.ASM9, writer) {
                @Override public void visit(int version, int access, String name, String signature, String parent, String[] interfaces) {
                    super.visit(version, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, subject, null, "java/lang/Object", null);
                }
                @Override public org.objectweb.asm.FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) { return null; }
                @Override public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                    boolean keep = queue ? name.equals("queuePlayerCircle")
                            : name.equals("colorName") || name.equals("drawCircle") && descriptor.equals(STATE_DESCRIPTOR);
                    if (!keep) return null;
                    return new MethodVisitor(Opcodes.ASM9, super.visitMethod(access, name, descriptor, signature, exceptions)) {
                        @Override public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
                            super.visitFieldInsn(opcode, owner.equals(WORLD) ? CAPTURE : owner, name, descriptor);
                        }
                        @Override public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean itf) {
                            if (queue && (name.equals("getString") || owner.equals("java/lang/Integer") && name.equals("toString")))
                                throw new AssertionError("Queue still resolves an eager player name");
                            if (owner.equals(WORLD) && name.equals("isRecording")) owner = CAPTURE;
                            if (owner.equals(CIRCLE)) {
                                if (name.equals("colorName")) owner = ADAPTER;
                                else if (queue) {
                                    check(descriptor.equals(STATE_DESCRIPTOR), "queue must not use the consumers/model-offset overload");
                                    stateCalls++;
                                    owner = ADAPTER;
                                } else {
                                    owner = CAPTURE;
                                    name = "capture";
                                }
                            }
                            super.visitMethodInsn(opcode, owner, name, descriptor, itf);
                        }
                    };
                }
            }, ClassReader.SKIP_DEBUG);
        }
        return writer.toByteArray();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        checks++;
    }
}
