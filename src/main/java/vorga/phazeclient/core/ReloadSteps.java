package vorga.phazeclient.core;

/** Invalidate every independent cache before reporting a failed resource reload to Fabric. */
public final class ReloadSteps {
    private ReloadSteps() {}

    public static void run(Runnable... steps) {
        Throwable first = null;
        for (Runnable step : steps) {
            try {
                step.run();
            } catch (VirtualMachineError | ThreadDeath fatal) {
                throw fatal;
            } catch (RuntimeException | Error failure) {
                if (first == null) first = failure;
                else if (failure != first) first.addSuppressed(failure);
            }
        }
        if (first instanceof RuntimeException exception) throw exception;
        if (first instanceof Error error) throw error;
    }
}
