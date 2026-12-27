package vorga.phazeclient.implement.features.modules.world;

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
            if (changer.displayTime(52100) != 55000 || changer.displayTime(0) != 7000) {
                throw new AssertionError("Time override must retain the current world day");
            }
            changer.timeValue.setValue(24000);
            if (changer.displayTime(71999) != 48000 || changer.displayTime(72000) != 72000) {
                throw new AssertionError("Dawn must not add another day");
            }
            changer.setStateSilent(false);
            if (changer.displayTime(52500) != 52500) throw new AssertionError("Show the current clock immediately");
        } finally {
            changer.timeValue.setValue(previous);
            changer.setStateSilent(enabled);
        }
    }
}
