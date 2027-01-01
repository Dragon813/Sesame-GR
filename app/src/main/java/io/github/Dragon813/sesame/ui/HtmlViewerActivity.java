package io.github.Dragon813.sesame.ui;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import org.json.JSONObject;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;

import io.github.Dragon813.sesame.R;
import io.github.Dragon813.sesame.data.ConfigV2;
import io.github.Dragon813.sesame.data.Model;
import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.model.normal.base.BaseModel;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.ToastUtil;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

public class HtmlViewerActivity extends BaseActivity {
    private static final String PREFS_NAME = "html_viewer_prefs";
    private static final String KEY_AUTO_REFRESH = "auto_refresh_enabled";

    MyWebView mWebView;
    ProgressBar pgb;
    Uri uri;
    Boolean canClear;

    /** 是否为本地日志文件（日志增强功能仅对本地日志启用） */
    private boolean isLocalLogFile;
    /** 自动刷新开关（工具栏复选框控制） */
    private boolean autoRefreshEnabled;
    /** 当前查询关键字 */
    private String searchKeyword = "";

    private LinearLayout logToolbar;
    private EditText etLogSearch;
    private Switch cbAutoRefresh;

    /** 记录详情自动追加滚动定时任务 */
    private final Handler autoScrollHandler = new Handler(Looper.getMainLooper());
    private Runnable autoScrollRunnable;
    /** 已展示到文件中的字节位置，-1=尚未就绪 */
    private long logReadOffset = -1;
    /** 文件末尾不足一行的字节，等待下次追加 */
    private byte[] logPendingBytes;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_html_viewer);
        setBaseSubtitleTextColor(ContextCompat.getColor(this, R.color.textColorPrimary));

        mWebView = findViewById(R.id.mwv_webview);
        pgb = findViewById(R.id.pgb_webview);
        logToolbar = findViewById(R.id.log_toolbar);
        etLogSearch = findViewById(R.id.et_log_search);
        cbAutoRefresh = findViewById(R.id.cb_log_auto_refresh);

        setupToolbar();

        mWebView.setWebChromeClient(
                new WebChromeClient() {
                    @SuppressLint("WrongConstant")
                    @Override
                    public void onProgressChanged(WebView view, int progress) {
                        pgb.setProgress(progress);
                        if (progress < 100) {
                            setBaseSubtitle("Loading...");
                            pgb.setVisibility(View.VISIBLE);
                        } else {
                            setBaseSubtitle(mWebView.getTitle());
                            pgb.setVisibility(View.GONE);
                            if (isLocalLogFile) {
                                // 整页加载完成：以此为追加基线，后续只追加新增内容
                                resetLogReadOffset();
                                // 首次渲染日志：时间着色 + 高亮已有查询词 + 注入样式
                                evaluateJs(buildRenderInitJs(searchKeyword));
                            }
                        }
                    }
                }
        );
    }

    private void setupToolbar() {
        findViewById(R.id.btn_log_search).setOnClickListener(v -> doSearch());
        cbAutoRefresh.setOnCheckedChangeListener((CompoundButton buttonView, boolean isChecked) -> {
            autoRefreshEnabled = isChecked;
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .putBoolean(KEY_AUTO_REFRESH, isChecked).apply();
            if (isChecked) {
                startAutoScroll();
            } else {
                stopAutoScroll();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        Intent intent = getIntent();
        WebSettings settings = mWebView.getSettings();
        if (intent != null) {
            if (intent.getBooleanExtra("nextLine", true)) {
                settings.setTextZoom(85);
                settings.setUseWideViewPort(false);
            } else {
                settings.setTextZoom(100);
                settings.setUseWideViewPort(true);
            }
            uri = intent.getData();
            canClear = intent.getBooleanExtra("canClear", false);
            isLocalLogFile = uri != null
                    && "file".equalsIgnoreCase(uri.getScheme())
                    && uri.getPath() != null
                    && uri.getPath().toLowerCase(Locale.getDefault()).endsWith(".log");

            if (isLocalLogFile) {
                // 日志增强（时间着色/查询/流行动画）依赖 JS
                settings.setJavaScriptEnabled(true);
                logToolbar.setVisibility(View.VISIBLE);
                // 自动刷新状态持久化：沿用用户上次的开关；从未设置过时沿用调用方传入的 autoScrollToBottom
                SharedPreferences refreshPrefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
                autoRefreshEnabled = refreshPrefs.contains(KEY_AUTO_REFRESH)
                        ? refreshPrefs.getBoolean(KEY_AUTO_REFRESH, false)
                        : intent.getBooleanExtra("autoScrollToBottom", false);
                cbAutoRefresh.setChecked(autoRefreshEnabled);
            } else {
                logToolbar.setVisibility(View.GONE);
                autoRefreshEnabled = false;
            }
            if (uri != null) {
                mWebView.loadUrl(uri.toString());
            }
            startAutoScroll();
            return;
        }
        settings.setTextZoom(100);
        settings.setUseWideViewPort(true);
    }

    @Override
    protected void onPause() {
        stopAutoScroll();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        stopAutoScroll();
        super.onDestroy();
    }

    private void evaluateJs(String script) {
        try {
            mWebView.evaluateJavascript(script, null);
        } catch (Throwable t) {
            Log.printStackTrace(t);
        }
    }

    /* ============================ 查询 ============================ */

    private void doSearch() {
        if (!isLocalLogFile) {
            return;
        }
        String input = etLogSearch.getText() == null ? "" : etLogSearch.getText().toString();
        searchKeyword = input.trim();
        evaluateJs(buildHighlightJs(searchKeyword));
        if (TextUtils.isEmpty(searchKeyword)) {
            ToastUtil.show(this, "已显示全部");
        } else {
            ToastUtil.show(this, "仅显示包含「" + searchKeyword + "」的行");
        }
    }

    /**
     * 查询过滤：设置关键字后只显示匹配行，其余隐藏；关键字为空则恢复全部。
     */
    private String buildHighlightJs(String keyword) {
        String kw = JSONObject.quote(keyword == null ? "" : keyword);
        return "(function(){"
                + "window.__sesameKw=" + kw + ";"
                + "if(window.__sesameApplyFilter){window.__sesameApplyFilter();}"
                + "var root=document.getElementById('sesame-log-root');"
                + "if(root){var lines=root.querySelectorAll('.log-line');"
                + "for(var i=0;i<lines.length;i++){"
                + "if(lines[i].style.display!=='none'){lines[i].scrollIntoView({block:'start'});break;}}}"
                + "})()";
    }

    /* ============================ 自动刷新 ============================ */

    private void startAutoScroll() {
        stopAutoScroll();
        logReadOffset = -1;
        logPendingBytes = null;
        if (!isLocalLogFile || !autoRefreshEnabled) {
            return;
        }
        int seconds = getAutoScrollSeconds();
        if (seconds <= 0) {
            return;
        }
        autoScrollRunnable = new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                appendNewLogContent();
                autoScrollHandler.postDelayed(this, seconds * 1000L);
            }
        };
        autoScrollHandler.postDelayed(autoScrollRunnable, seconds * 1000L);
    }

    private void stopAutoScroll() {
        if (autoScrollRunnable != null) {
            autoScrollHandler.removeCallbacks(autoScrollRunnable);
            autoScrollRunnable = null;
        }
    }

    /** 整页加载完成后，记录当前文件末尾作为追加起点 */
    private void resetLogReadOffset() {
        logPendingBytes = null;
        if (uri == null) {
            logReadOffset = -1;
            return;
        }
        File file = new File(uri.getPath());
        logReadOffset = file.exists() ? file.length() : -1;
    }

    /** 读取并追加文件新增的完整日志行（流式淡入 + 自动滚动） */
    private void appendNewLogContent() {
        if (uri == null) {
            return;
        }
        if (logReadOffset < 0) {
            // 未收到加载完成回调时的兜底：以当前文件末尾作为基线，下一轮开始追加
            resetLogReadOffset();
            return;
        }
        final File file = new File(uri.getPath());
        long length = file.exists() ? file.length() : 0;
        if (length < logReadOffset) {
            // 文件被清空或截断（如手动清空记录）：整页重载重建渲染
            logReadOffset = -1;
            logPendingBytes = null;
            mWebView.reload();
            return;
        }
        String text = readNewCompleteLines(file, length);
        if (text.isEmpty()) {
            return;
        }
        String script = buildAppendLinesJs(text);
        evaluateJs(script);
    }

    private String buildAppendLinesJs(String text) {
        // 只把新行推入 JS 队列，由 __sesameFlush 每 120ms 追加一行，形成逐条流出的效果
        return "(function(){"
                + "if(window.__sesamePushLines){window.__sesamePushLines(" + JSONObject.quote(text) + ");}"
                + "})()";
    }

    /**
     * 把纯文本 <pre> 重渲染为带样式行，时间着色，关键字高亮，并定义后续追加用的格式化函数。
     */
    private String buildRenderInitJs(String keyword) {
        String kw = JSONObject.quote(keyword == null ? "" : keyword);
        return "(function(){"
                // 注入样式：时间戳蓝色、命中黄色、新日志淡入上移（流体）
                + "if(!document.getElementById('sesame-log-style')){"
                + "var st=document.createElement('style');st.id='sesame-log-style';"
                + "st.textContent='body{margin:6px 8px;color:#222;font-size:14px;}'"
                + "+'.log-line{white-space:pre-wrap;word-break:break-all;line-height:1.6em;margin-bottom:2px;}'"
                + "+'.log-time{color:#E91E63;font-weight:bold;margin-right:6px;}'"
                + "+'mark.log-hit{background:#FFEB3B;color:#000;}'"
                + "+'.log-enter{animation:sesameIn .3s ease-out;}'"
                + "+'@keyframes sesameIn{from{opacity:0;transform:translateY(10px);}to{opacity:1;transform:none;}}';"
                + "document.head.appendChild(st);}"
                // 查询过滤：只显示匹配行，其余隐藏；清洗查询词时恢复全部
                + "window.__sesameLineMatches=function(raw){"
                + "var kw=window.__sesameKw||'';"
                + "if(!kw){return true;}"
                + "return String(raw).toLowerCase().indexOf(kw.toLowerCase())>=0;};"
                + "window.__sesameApplyFilter=function(){"
                + "var root=document.getElementById('sesame-log-root');"
                + "if(!root){return 0;}"
                + "var lines=root.querySelectorAll('.log-line');var n=0;"
                + "for(var i=0;i<lines.length;i++){"
                + "var raw=lines[i].getAttribute('data-raw');"
                + "if(raw===null){raw=lines[i].textContent;lines[i].setAttribute('data-raw',raw);}"
                + "var show=window.__sesameLineMatches(raw);"
                + "lines[i].style.display=show?'':'none';"
                + "if(show){lines[i].innerHTML=window.__sesameFmtLine?window.__sesameFmtLine(raw):raw;n++;}"
                + "}return n;};"
                // 逐条流出队列：每次只取一行追加，避免一次性出现一大片
                + "window.__sesameQueue=[];"
                + "window.__sesameFlushing=false;"
                + "window.__sesameFlushDelay=120;"
                + "window.__sesamePushLines=function(raw){"
                + "var parts=String(raw).split('\\n');"
                + "for(var i=0;i<parts.length;i++){"
                + "if(parts[i].length===0&&i===parts.length-1){break;}"
                + "window.__sesameQueue.push(parts[i]);}"
                + "window.__sesameFlushDelay=120;"
                + "if(!window.__sesameFlushing){window.__sesameFlushing=true;window.__sesameFlush();}};"
                + "window.__sesameFlush=function(){"
                + "var root=document.getElementById('sesame-log-root');"
                + "if(!root){window.__sesameFlushing=false;return;}"
                + "if(window.__sesameQueue.length===0){window.__sesameFlushing=false;return;}"
                + "var line=window.__sesameQueue.shift();"
                + "var d=document.createElement('div');d.className='log-line log-enter';"
                + "d.setAttribute('data-raw',line);"
                + "d.innerHTML=window.__sesameFmtLine?window.__sesameFmtLine(line):line;"
                + "if(window.__sesameLineMatches&&!window.__sesameLineMatches(line)){d.style.display='none';}"
                + "root.appendChild(d);"
                + "window.scrollTo(0,document.body.scrollHeight);"
                + "setTimeout(window.__sesameFlush,window.__sesameFlushDelay);};"
                // 行格式化函数：2026-12-12 10:00:00.000 或 12-12 10:00:00.000 形式的时间着色 + 关键字高亮
                + "window.__sesameFmtLine=function(raw){"
                + "var s=String(raw==null?'':raw);"
                + "var kw=window.__sesameKw||'';"
                + "var m=s.match(/^(\\d{2}:\\d{2}:\\d{2}\\.\\d{3})(.*)$/);"
                + "var time=m?m[1]:'';var body=m?m[2]:s;"
                + "var outHtml=time?('<span class=\"log-time\">'+time+'</span>'):'';"
                + "if(kw){"
                + "var lowerBody=body.toLowerCase();var lowerKw=kw.toLowerCase();var pos=0;var idx;"
                + "while((idx=lowerBody.indexOf(lowerKw,pos))>=0){"
                + "outHtml+=escapeHtml(body.substring(pos,idx));"
                + "outHtml+='<mark class=\"log-hit\">'+escapeHtml(body.substring(idx,idx+kw.length))+'</mark>';"
                + "pos=idx+kw.length;}"
                + "outHtml+=escapeHtml(body.substring(pos));"
                + "}else{outHtml+=escapeHtml(body);}"
                + "return outHtml;};"
                + "function escapeHtml(t){return String(t).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');}"
                + "window.__sesameKw=" + kw + ";"
                // 读取原始 <pre> 文本并按行重建
                + "var pre=document.querySelector('pre');"
                + "var rawText=pre?pre.textContent:'';"
                + "var root=document.getElementById('sesame-log-root');"
                + "if(!root){root=document.createElement('div');root.id='sesame-log-root';"
                + "document.body.appendChild(root);}"
                + "root.innerHTML='';"
                + "pre.style.display='none';"
                + "var lines=rawText.split('\\n');"
                + "while(lines.length>0&&lines[lines.length-1].length===0){lines.pop();}"
                + "for(var i=0;i<lines.length;i++){var d=document.createElement('div');"
                + "d.className='log-line';d.setAttribute('data-raw',lines[i]);"
                + "d.innerHTML=window.__sesameFmtLine(lines[i]);root.appendChild(d);}"
                // 打开直接定位到底部（最新日志）
                + "window.scrollTo(0,document.body.scrollHeight);"
                + "})()";
    }

    /**
     * 从 logReadOffset 读到文件末尾，只返回以换行结尾的完整内容；
     * 末尾不足一行的字节缓存到下次，避免出现半行或半个多字节字符。
     */
    private String readNewCompleteLines(File file, long length) {
        byte[] chunk = new byte[(int) (length - logReadOffset)];
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            raf.seek(logReadOffset);
            raf.readFully(chunk);
        } catch (Exception e) {
            Log.printStackTrace(e);
            return "";
        }
        logReadOffset = length;
        byte[] data;
        if (logPendingBytes == null || logPendingBytes.length == 0) {
            data = chunk;
        } else {
            data = new byte[logPendingBytes.length + chunk.length];
            System.arraycopy(logPendingBytes, 0, data, 0, logPendingBytes.length);
            System.arraycopy(chunk, 0, data, logPendingBytes.length, chunk.length);
            logPendingBytes = null;
        }
        int lastNewline = -1;
        for (int i = data.length - 1; i >= 0; i--) {
            if (data[i] == '\n') {
                lastNewline = i;
                break;
            }
        }
        if (lastNewline < 0) {
            logPendingBytes = data;
            return "";
        }
        logPendingBytes = Arrays.copyOfRange(data, lastNewline + 1, data.length);
        return new String(data, 0, lastNewline + 1, StandardCharsets.UTF_8);
    }

    /**
     * 读取「记录自动刷新滚动间隔(秒)」配置。
     * 尚未加载过配置时（例如刚启动就直接查看记录），仅在已有当前账号的情况下按账号加载一次。
     */
    private int getAutoScrollSeconds() {
        IntegerModelField field = BaseModel.getLogAutoScrollSeconds();
        if (field == null) {
            String uid = UserIdMap.getCurrentUid();
            try {
                Model.initAllModel();
                // 没有当前账号时跳过加载，避免记录页产生误导性的“加载配置: 默认”日志
                if (uid != null && !uid.isEmpty()) {
                    ConfigV2.load(uid);
                }
            } catch (Throwable ignored) {
            }
            field = BaseModel.getLogAutoScrollSeconds();
        }
        Integer value = field == null ? null : field.getValue();
        return value == null ? 0 : Math.max(0, value);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 1, getString(R.string.export_file));
        if (canClear) {
            menu.add(0, 2, 2, getString(R.string.clear_file));
        }
        menu.add(0, 3, 3, getString(R.string.open_with_other_browser));
        menu.add(0, 4, 4, getString(R.string.copy_the_url));
        menu.add(0, 5, 5, getString(R.string.scroll_to_top));
        menu.add(0, 6, 6, getString(R.string.scroll_to_bottom));
        return super.onCreateOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case 1:
                if (uri != null) {
                    String path = uri.getPath();
                    if (path != null) {
                        File exportFile = FileUtil.exportFile(new File(path));
                        if (exportFile != null) {
                            ToastUtil.show(this, "文件已导出到: " + exportFile.getPath());
                        }
                    }
                }
                break;

            case 2:
                if (uri != null) {
                    String path = uri.getPath();
                    if (path != null) {
                        File file = new File(path);
                        if (FileUtil.clearFile(file)) {
                            ToastUtil.show(this, "文件已清空");
                            // 清空后重建渲染基线，让 JS 端重新渲染空内容
                            logReadOffset = -1;
                            logPendingBytes = null;
                            mWebView.reload();
                        }
                    }
                }
                break;

            case 3:
                if (uri != null) {
                    String scheme = uri.getScheme();
                    if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
                        startActivity(intent);
                    } else if ("file".equalsIgnoreCase(scheme)) {
                        ToastUtil.show(this, "该文件不支持用浏览器打开");
                    } else {
                        ToastUtil.show(this, "不支持用浏览器打开");
                    }
                }
                break;

            case 4:
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText(null, mWebView.getUrl()));
                ToastUtil.show(this, getString(R.string.copy_success));
                break;

            case 5:
                mWebView.scrollTo(0, 0);
                break;

            case 6:
                mWebView.scrollToBottom();
                break;
        }
        return true;
    }
}
