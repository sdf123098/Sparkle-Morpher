package com.micaftic.morpher.client.gui.custom.configs;

import com.micaftic.morpher.client.gui.custom.AbstractConfig;

public class CheckboxConfig extends AbstractConfig {
    public static final String TYPE = "checkbox";

    public CheckboxConfig(String title, String description, String value) {
        super(TYPE, title, description, value);
    }

    public CheckboxConfig(String title, String description, String value, String writeProgram) {
        super(TYPE, title, description, value, writeProgram);
    }
}