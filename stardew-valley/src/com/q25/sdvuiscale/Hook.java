package com.q25.sdvuiscale;

import android.content.res.Resources;
import android.util.DisplayMetrics;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Stardew Valley (Android) sizes its menus from
 * max(densityDpi, xdpi, ydpi) of getResources().getDisplayMetrics():
 *   MenuButtonScale = ppi * 0.225 * k / 64, k = 1 if 720/ppi <= 4, 1.25 if <= 5, else 1.5.
 * Q25 reports 294 dpi -> 1.03. Reporting 180 dpi -> 0.63 (the smallest the formula allows on 720 px).
 * Only Stardew's process is hooked; it gets a copy of the metrics, the real object is untouched.
 */
public class Hook implements IXposedHookLoadPackage {
    static final String PKG = "com.chucklefish.stardewvalley";
    static final int PPI = 180;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpp) throws Throwable {
        if (!PKG.equals(lpp.packageName)) return;
        XposedHelpers.findAndHookMethod(Resources.class, "getDisplayMetrics", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                DisplayMetrics src = (DisplayMetrics) param.getResult();
                if (src == null) return;
                DisplayMetrics m = new DisplayMetrics();
                m.setTo(src);
                m.xdpi = PPI;
                m.ydpi = PPI;
                if (m.densityDpi > PPI) m.densityDpi = PPI;
                param.setResult(m);
            }
        });
        XposedBridge.log("SDV UI Scale: reporting " + PPI + " dpi to " + PKG);
    }
}
