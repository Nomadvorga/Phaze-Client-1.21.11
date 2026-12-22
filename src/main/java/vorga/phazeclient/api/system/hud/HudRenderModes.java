package vorga.phazeclient.api.system.hud;

public final class HudRenderModes {
    public enum Mode { DIRECT, CAPTURE, LOGIC }
    private Mode mode = Mode.DIRECT;
    public boolean isBatchPass() { return mode == Mode.CAPTURE; }
    public boolean includesBlur() { return mode == Mode.CAPTURE; }
    public boolean isLogicOnlyPass() { return mode == Mode.LOGIC; }
    public void run(Mode next, Runnable render) {
        Mode previous = mode;
        mode = next;
        try { render.run(); } finally { mode = previous; }
    }
    public void reset() { mode = Mode.DIRECT; }
}
