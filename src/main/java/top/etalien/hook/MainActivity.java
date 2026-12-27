package top.etalien.hook;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.ScrollView;
import android.widget.TextView;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText("外星仔助手 · Xposed 模块 v1.1\n\n"
                + "作用域：com.etalien.booster（外星仔加速器）\n"
                + "模块包名：top.etalien.hook\n"
                + "入口类：top.etalien.hook.MainHook\n\n"
                + "使用步骤：\n"
                + "1. 打开 LSPosed 管理器 → 模块 → 启用「外星仔助手」。\n"
                + "2. 在「外星仔加速器」作用域中勾选本模块。\n"
                + "3. 强行停止并重新打开外星仔加速器。\n\n"
                + "功能：免广告领时长（含本地次数/间隔限制绕过、广告加载失败兜底、补发校验绕过）。");
        tv.setTextSize(16f);
        tv.setGravity(Gravity.START);
        tv.setPadding(48, 96, 48, 48);
        sv.addView(tv);
        setContentView(sv);
    }
}
