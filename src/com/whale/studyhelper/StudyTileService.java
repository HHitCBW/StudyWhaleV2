package com.whale.studyhelper;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * Android 原生下拉快捷磁贴（Quick Settings Tile）：一键查看状态并启停/暂停后台刷课。
 */
public class StudyTileService extends TileService {

    static void requestRefresh(Context ctx) {
        if (ctx == null) return;
        try {
            TileService.requestListeningState(ctx.getApplicationContext(),
                    new ComponentName(ctx.getApplicationContext(), StudyTileService.class));
        } catch (Throwable ignored) {}
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        syncTile();
    }

    @Override
    public void onClick() {
        super.onClick();
        if (StudyState.serviceRunning) {
            Intent it = new Intent(this, StudyWebService.class);
            it.setAction(StudyWebService.ACTION_TOGGLE_PAUSE);
            try {
                startService(it);
            } catch (Throwable ignored) {}
        } else {
            StudyPlanManager plan = Prefs.studyPlan(this);
            boolean overlayOk = android.provider.Settings.canDrawOverlays(this);
            if (plan != null && !plan.isEmpty() && overlayOk) {
                Intent it = new Intent(this, StudyWebService.class);
                it.setAction(StudyWebService.ACTION_START_PLAN);
                try {
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(it);
                    else startService(it);
                } catch (Throwable ignored) {}
            } else {
                Intent open = new Intent(this, MainActivity.class);
                open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                try {
                    startActivityAndCollapse(open);
                } catch (Throwable ignored) {}
            }
        }
        syncTile();
    }

    private void syncTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        if (StudyState.serviceRunning) {
            if (StudyState.userPaused || !StudyState.guardPauseReason.isEmpty() || StudyState.captchaAlert) {
                tile.setState(Tile.STATE_INACTIVE);
                tile.setLabel("小鲸鱼 · 已暂停");
            } else {
                tile.setState(Tile.STATE_ACTIVE);
                tile.setLabel("小鲸鱼 · 刷课中");
            }
        } else {
            tile.setState(Tile.STATE_INACTIVE);
            tile.setLabel("网课小鲸鱼");
        }
        try {
            tile.updateTile();
        } catch (Throwable ignored) {}
    }
}
