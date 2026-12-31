package com.sidepanel.lite;

public final class PinnedApp {
    public final String packageName;
    public boolean openFloating;

    public PinnedApp(String packageName, boolean openFloating) {
        this.packageName = packageName;
        this.openFloating = openFloating;
    }
}
