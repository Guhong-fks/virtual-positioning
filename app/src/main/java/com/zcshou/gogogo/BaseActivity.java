package com.zcshou.gogogo;

import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

public class BaseActivity extends AppCompatActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    /**
     * 统一全版本（Android 8 ~ 16+）Edge-to-Edge 安全区适配：
     * - 显式关闭 decorFitsSystemWindows，使 Android 14 与 Android 15+ 走完全一致的 WindowInsets 路径，
     *   彻底消除 Android 15 上传统 ActionBar 遮挡顶部内容卡片的问题
     * - topInsetTarget（顶部 Toolbar 容器）：自动填充状态栏高度的 paddingTop，让标题栏主色自然延伸至状态栏下方
     * - bottomInsetTarget（底部列表或主内容容器）：自动填充导航栏/手势条高度的 paddingBottom
     */
    @SuppressWarnings("deprecation")
    protected void applySystemBarInsets(View topInsetTarget, View bottomInsetTarget, boolean darkHeader) {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);

        boolean isNight = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (controller != null) {
            controller.setAppearanceLightStatusBars(!darkHeader);
            controller.setAppearanceLightNavigationBars(!isNight);
        }

        if (topInsetTarget != null) {
            final int baseLeft = topInsetTarget.getPaddingLeft();
            final int baseTop = topInsetTarget.getPaddingTop();
            final int baseRight = topInsetTarget.getPaddingRight();
            final int baseBottom = topInsetTarget.getPaddingBottom();
            ViewCompat.setOnApplyWindowInsetsListener(topInsetTarget, (v, insets) -> {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                        | WindowInsetsCompat.Type.displayCutout());
                v.setPadding(baseLeft + bars.left, baseTop + bars.top, baseRight + bars.right, baseBottom);
                return insets;
            });
            ViewCompat.requestApplyInsets(topInsetTarget);
        }

        if (bottomInsetTarget != null) {
            final int baseLeft = bottomInsetTarget.getPaddingLeft();
            final int baseTop = bottomInsetTarget.getPaddingTop();
            final int baseRight = bottomInsetTarget.getPaddingRight();
            final int baseBottom = bottomInsetTarget.getPaddingBottom();
            ViewCompat.setOnApplyWindowInsetsListener(bottomInsetTarget, (v, insets) -> {
                Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                v.setPadding(baseLeft + bars.left, baseTop, baseRight + bars.right, baseBottom + bars.bottom);
                return insets;
            });
            ViewCompat.requestApplyInsets(bottomInsetTarget);
        }
    }
}
