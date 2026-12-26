package vorga.phazeclient.implement.features.modules.other;

import vorga.phazeclient.api.feature.module.Module;

public final class TimeChangerChecks {
    public static void main(String[] args) throws Exception {
        TimeChanger changer = TimeChanger.getInstance();
        boolean enabled = changer.state;
        float previous = changer.timeValue.getValue();
        try {
            for (String hook : new String[]{"activate", "deactivate"}) {
                if (TimeChanger.class.getMethod(hook).getDeclaringClass() != Module.class) {
                    throw new AssertionError("No world writes on " + hook);
                }
            }
            changer.timeValue.setValue(7000);
            changer.setStateSilent(true);
            if (changer.displayTime(52100) != 7000 || changer.displayTime(0) != 7000) {
                throw new AssertionError("Display override must be independent of the loaded world");
            }
            changer.setStateSilent(false);
            if (changer.displayTime(52500) != 52500) throw new AssertionError("Show the current clock immediately");
        } finally {
            changer.timeValue.setValue(previous);
            changer.setStateSilent(enabled);
        }
    }
}
