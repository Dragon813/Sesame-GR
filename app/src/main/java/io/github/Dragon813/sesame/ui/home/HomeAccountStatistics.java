package io.github.Dragon813.sesame.ui.home;

import android.app.Activity;
import io.github.Dragon813.sesame.R;

/* JADX INFO: loaded from: classes.dex */
public final class HomeAccountStatistics {
    private final HomeAccountPanel panel;

    public HomeAccountStatistics(Activity activity) {
        this.panel = (HomeAccountPanel) activity.findViewById(R.id.home_orchard_statistics);
    }

    public void refresh() {
        HomeAccountPanel homeAccountPanel = this.panel;
        if (homeAccountPanel != null) {
            homeAccountPanel.refresh();
        }
    }
}
