package vorga.phazeclient.implement.menu;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;

/** One temporary IAS title-screen override per menu visit, including any number of resizes. */
final class MainMenuIasOverrides {
    private static final Logger LOG = LoggerFactory.getLogger(MainMenuIasOverrides.class);
    private boolean attempted;
    private Field titleText;
    private Field titleButton;
    private boolean previousText;
    private boolean previousButton;

    void apply() {
        apply("ru.vidtu.ias.config.IASConfig");
    }

    void apply(String configClassName) {
        if (attempted) return;
        attempted = true;
        try {
            Class<?> config = Class.forName(configClassName);
            Field text = config.getField("titleText");
            Field button = config.getField("titleButton");
            previousText = text.getBoolean(null);
            previousButton = button.getBoolean(null);
            text.setBoolean(null, false);
            titleText = text;
            button.setBoolean(null, false);
            titleButton = button;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            LOG.debug("Cannot apply IAS title options", error);
            restoreFields();
        }
    }

    void restore() {
        restoreFields();
        attempted = false;
    }

    private void restoreFields() {
        restoreField(titleText, previousText);
        restoreField(titleButton, previousButton);
        titleText = null;
        titleButton = null;
    }

    private static void restoreField(Field field, boolean value) {
        if (field == null) return;
        try {
            field.setBoolean(null, value);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
            LOG.debug("Cannot restore IAS field " + field.getName(), error);
        }
    }
}
