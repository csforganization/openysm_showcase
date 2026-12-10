package org.openysm.showcase.resource.models.forms;

public class CheckboxConfig extends AbstractConfig {
    public static final String TYPE = "checkbox";

    public CheckboxConfig(String title, String description, String value) {
        super(TYPE, title, description, value);
    }
}