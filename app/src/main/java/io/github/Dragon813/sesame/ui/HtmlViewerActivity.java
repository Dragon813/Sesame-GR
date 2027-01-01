package io.github.Dragon813.sesame.ui;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import io.github.Dragon813.sesame.R;
import io.github.Dragon813.sesame.data.ConfigV2;
import io.github.Dragon813.sesame.data.Model;
import io.github.Dragon813.sesame.data.modelFieldExt.IntegerModelField;
import io.github.Dragon813.sesame.model.normal.base.BaseModel;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.LanguageUtil;
import io.github.Dragon813.sesame.util.Log;
import io.github.Dragon813.sesame.util.ToastUtil;
import io.github.Dragon813.sesame.util.idMap.UserIdMap;

public class HtmlViewerActivity extends BaseActivity {
    MyWebView mWebView;
    ProgressBar pgb;
    Uri uri;
    Boolean canClear;

    /** 记录详情自动追加滚动定时任务 */
    private final Handler autoScrollHandler = new Handler(Looper.getMainLooper());
    private Runnable autoScrollRunnable;
    private boolean autoScrollToBottom;
    /** 已展示到文件中的字节位置，-1=尚未就绪 */
    private long logReadOffset = -1;
    /** 文件末尾不足一行的字节，等待下次追加 */
    private byte[] logPendingBytes;
    /** 当前字体缩放百分比，0=尚未初始化 */
    private int textZoom;
    private static final int TEXT_ZOOM_STEP = 10;
    private static final int TEXT_ZOOM_MIN = 50;
    private static final int TEXT_ZOOM_MAX = 200;
    /** 判定页面停留在底部的容差(px), 避免初始滚动/字体缩放后差几像素被误判为用户在看历史记录 */
    private static final int LOG_BOTTOM_TOLERANCE_PX = 48;

    /** 日志筛选条与状态提示 */
    private LinearLayout layoutLogFilter;
    private EditText etLogFilter;
    private TextView tvLogFilterStatus;
    private TextView btnLogFilterMode;
    private String filterKeyword = "";
    private boolean filterMatchAll = false;
    private boolean filterScriptReady;

    private static final String FILTER_INIT_JS =
            "(function(){"
                    + "if(window.__logFilter){return;}"
                    + "var pre=null,raw='',kw='',kws=[],matchAll=false,total=0,matched=0,rendered=false;"
                    + "function esc(s){return String(s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');}"
                    + "function q(){var p=document.querySelector('pre');if(p)return p;"
                    + "p=document.createElement('pre');p.style.whiteSpace='pre-wrap';p.style.wordBreak='break-word';"
                    + "var t=document.body?document.body.innerText:'';if(document.body){document.body.innerHTML='';document.body.appendChild(p);}"
                    + "p.textContent=t;return p;}"
                    + "function count(s){if(!s)return 0;var a=s.split('\\n');return a.length-(a[a.length-1]===''?1:0);}"
                    + "function parse(){kw=(kw||'').trim();kws=kw?kw.toLowerCase().split(/\\s+/):[];}"
                    + "function ok(line){if(!kws.length)return true;var low=line.toLowerCase();"
                    + "if(matchAll){for(var i=0;i<kws.length;i++){if(low.indexOf(kws[i])<0)return false;}return true;}"
                    + "for(var j=0;j<kws.length;j++){if(low.indexOf(kws[j])>=0)return true;}return false;}"
                    + "function mark(line){"
                    + "if(!kws.length)return esc(line);"
                    + "var low=line.toLowerCase(),pos=0,out='';"
                    + "while(pos<line.length){var best=-1,bl=0;"
                    + "for(var i=0;i<kws.length;i++){var idx=low.indexOf(kws[i],pos);if(idx>=0&&(best<0||idx<best||(idx===best&&kws[i].length>bl))){best=idx;bl=kws[i].length;}}"
                    + "if(best<0){out+=esc(line.substring(pos));break;}"
                    + "if(best>pos)out+=esc(line.substring(pos,best));"
                    + "out+='<mark style=\"background:#FFE58F;color:#1F2937;border-radius:2px;padding:0 1px\">'+esc(line.substring(best,best+bl))+'</mark>';"
                    + "pos=best+bl;}"
                    + "return out;}"
                    + "function init(){if(rendered)return;rendered=true;pre=q();raw=pre.textContent||'';total=count(raw);matched=total;}"
                    + "function render(){init();var lines=raw.split('\\n');if(lines.length&&lines[lines.length-1]==='')lines.pop();total=lines.length;"
                    + "if(!kws.length){pre.innerHTML=esc(raw);matched=total;return matched+'|'+total;}"
                    + "var h='';matched=0;"
                    + "for(var i=0;i<lines.length;i++){var line=lines[i];if(ok(line)){matched++;h+='<div>'+mark(line)+'</div>';}}"
                    + "pre.innerHTML=h;return matched+'|'+total;}"
                    + "function setKw(v,all){init();kw=(v||'');matchAll=(all!==false);parse();return render();}"
                    + "function append(t){init();raw+=t;var lines=t.split('\\n');if(lines.length&&lines[lines.length-1]==='')lines.pop();total+=lines.length;"
                    + "if(!kws.length){pre.insertAdjacentHTML('beforeend',esc(t));matched=total;}"
                    + "else{var h='';for(var i=0;i<lines.length;i++){var line=lines[i];if(ok(line)){matched++;h+='<div>'+mark(line)+'</div>';}}pre.insertAdjacentHTML('beforeend',h);}"
                    + "return matched+'|'+total;}"
                    + "window.__logFilter={init:init,setKw:setKw,append:append};"
                    + "})()";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_html_viewer);
        setBaseSubtitleTextColor(ContextCompat.getColor(this, R.color.textColorPrimary));

        mWebView = findViewById(R.id.mwv_webview);
        pgb = findViewById(R.id.pgb_webview);
        layoutLogFilter = findViewById(R.id.layout_log_filter);
        etLogFilter = findViewById(R.id.et_log_filter);
        tvLogFilterStatus = findViewById(R.id.tv_log_filter_status);
        btnLogFilterMode = findViewById(R.id.btn_log_filter_mode);
        findViewById(R.id.btn_log_filter).setOnClickListener(v -> applyFilterFromInput());
        findViewById(R.id.btn_log_filter_clear).setOnClickListener(v -> clearFilter());
        btnLogFilterMode.setOnClickListener(v -> {
            filterMatchAll = !filterMatchAll;
            updateFilterModeView();
            applyFilterKeyword();
        });
        etLogFilter.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                applyFilterFromInput();
                return true;
            }
            return false;
        });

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
                            if (autoScrollToBottom) {
                                // 整页加载完成：以此为追加基线，后续只追加新增内容
                                resetLogReadOffset();
                            }
                            mWebView.postDelayed(HtmlViewerActivity.this::injectFilterScriptAndApply, 50);
                            if (autoScrollToBottom) {
                                autoScrollHandler.postDelayed(HtmlViewerActivity.this::scrollLogToBottomJs, 200);
                            }
                        }
                    }
                }
        );
    }

    @Override
    protected void onResume() {
        super.onResume();
        Intent intent = getIntent();
        WebSettings settings = mWebView.getSettings();
        if (intent != null) {
            boolean nextLine = intent.getBooleanExtra("nextLine", true);
            if (textZoom <= 0) {
                int savedZoom = getSavedTextZoom();
                textZoom = savedZoom > 0 ? savedZoom : 100;
            }
            applyTextZoom();
            settings.setUseWideViewPort(!nextLine);
            uri = intent.getData();
            canClear = intent.getBooleanExtra("canClear", false);
            autoScrollToBottom = intent.getBooleanExtra("autoScrollToBottom", false);
            // 追加日志与筛选都依赖 evaluateJavascript，统一开启 JS
            settings.setJavaScriptEnabled(true);
            // 筛选每次从空白开始，不保留上次关键字
            filterKeyword = "";
            filterMatchAll = false;
            etLogFilter.setText("");
            updateFilterModeView();
            layoutLogFilter.setVisibility(View.GONE);
            tvLogFilterStatus.setText("");
            filterScriptReady = false;
            if (uri != null) {
                mWebView.loadUrl(uri.toString());
            }
            startAutoScroll();
            return;
        }
        if (textZoom <= 0) {
            textZoom = 100;
        }
        applyTextZoom();
        settings.setUseWideViewPort(true);
    }

    /** 调小记录页 WebView 实际字体，设置 100% 时约为原先 90% 的字号 */
    private void applyTextZoom() {
        WebSettings settings = mWebView.getSettings();
        settings.setDefaultFontSize(14);
        settings.setDefaultFixedFontSize(12);
        settings.setTextZoom(textZoom);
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

    private void startAutoScroll() {
        stopAutoScroll();
        logReadOffset = -1;
        logPendingBytes = null;
        if (!autoScrollToBottom) {
            return;
        }
        int seconds = getAutoScrollSeconds();
        if (seconds <= 0) {
            return;
        }
        // 定时只把新增的完整日志行追加到页面末尾，不再整页重刷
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

    /** 读取并追加文件新增的完整日志行 */
    private void appendNewLogContent() {
        if (uri == null) {
            return;
        }
        if (logReadOffset < 0) {
            // 未收到加载完成回调时的兜底：以当前文件末尾作为基线，下一轮开始追加
            resetLogReadOffset();
            return;
        }
        File file = new File(uri.getPath());
        long length = file.exists() ? file.length() : 0;
        // 文件被清空或截断（如手动清空记录）：回到整页刷新
        if (length < logReadOffset) {
            logReadOffset = -1;
            logPendingBytes = null;
            mWebView.reload();
            return;
        }
        if (length == logReadOffset) {
            return;
        }
        String text = readNewCompleteLines(file, length);
        if (text.isEmpty()) {
            return;
        }
        // 追加前先判断页面是否停留在底部：在底部则跟随滚动到最新日志，否则定住当前位置只追加
        String script = "(function(){var t=" + JSONObject.quote(text)
                + ";var se=document.scrollingElement||document.documentElement||document.body;"
                + "var vh=window.innerHeight||se.clientHeight||0;"
                + "var gap=se.scrollHeight-vh-se.scrollTop;"
                + "var follow=gap<=" + LOG_BOTTOM_TOLERANCE_PX + ";"
                + "var r='';"
                + "if(window.__logFilter){r=window.__logFilter.append(t);}"
                + "else{var p=document.querySelector('pre');"
                + "if(!p){p=document.createElement('pre');document.body.appendChild(p);}"
                + "p.appendChild(document.createTextNode(t));}"
                + "if(follow){var stick=function(){var sc=document.scrollingElement||document.documentElement||document.body;"
                + "if(sc){sc.scrollTop=sc.scrollHeight;}};"
                + "stick();"
                + "if(window.requestAnimationFrame){window.requestAnimationFrame(function(){stick();window.requestAnimationFrame(stick);});}"
                + "setTimeout(stick,80);}"
                + "return r+'|'+(follow?1:0);})()";
        mWebView.evaluateJavascript(script, value -> {
            String result = decodeJsString(value);
            boolean atBottom = result.endsWith("|1");
            if (result.endsWith("|1") || result.endsWith("|0")) {
                result = result.substring(0, result.length() - 2);
            }
            handleFilterStatusText(result);
            if (atBottom) {
                // 文本追加后布局可能延后完成，稍后再补一次滚动兜底
                autoScrollHandler.postDelayed(this::scrollLogToBottomJs, 150);
            }
        });
    }

    /** 仅在跟随最新日志时用 JS 滚动到底部，避免 WebView 原生滚动在追加后停在半行位置 */
    private void scrollLogToBottomJs() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        mWebView.evaluateJavascript("(function(){var sc=document.scrollingElement||document.documentElement||document.body;"
                + "if(sc){sc.scrollTop=sc.scrollHeight;}})()", null);
    }

    /** 页面加载完成后注入筛选脚本并恢复当前关键字。 */
    private void injectFilterScriptAndApply() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        filterScriptReady = false;
        mWebView.evaluateJavascript(FILTER_INIT_JS, value -> {
            filterScriptReady = true;
            applyFilterKeyword();
        });
    }

    /** 把当前 filterKeyword 应用到页面并刷新状态提示。 */
    private void applyFilterKeyword() {
        if (!filterScriptReady) {
            return;
        }
        String script = "(function(){var f=window.__logFilter;if(!f)return '';return f.setKw("
                + JSONObject.quote(filterKeyword) + "," + filterMatchAll + ");})()";
        mWebView.evaluateJavascript(script, this::handleFilterStatusResult);
    }

    private void updateFilterModeView() {
        if (btnLogFilterMode != null) {
            btnLogFilterMode.setText(filterMatchAll ? R.string.log_filter_mode_all : R.string.log_filter_mode_any);
        }
    }

    private void handleFilterStatusResult(String value) {
        handleFilterStatusText(decodeJsString(value));
    }

    private void handleFilterStatusText(String text) {
        if (text == null || !text.contains("|")) {
            return;
        }
        String[] parts = text.split("\\|", 2);
        if (filterKeyword == null || filterKeyword.isEmpty()) {
            tvLogFilterStatus.setText("");
        } else {
            tvLogFilterStatus.setText(getString(R.string.log_filter_count, parts[0], parts[1]));
        }
    }

    private static String decodeJsString(String value) {
        if (value == null) {
            return "";
        }
        try {
            return new JSONArray("[" + value + "]").optString(0);
        } catch (Throwable t) {
            return value;
        }
    }

    private void applyFilterFromInput() {
        if (etLogFilter == null) {
            return;
        }
        String keyword = etLogFilter.getText().toString().trim();
        etLogFilter.setText(keyword);
        etLogFilter.setSelection(keyword.length());
        filterKeyword = keyword;
        applyFilterKeyword();
        hideKeyboard();
    }

    private void clearFilter() {
        if (etLogFilter != null) {
            etLogFilter.setText("");
        }
        filterKeyword = "";
        filterMatchAll = false;
        updateFilterModeView();
        if (layoutLogFilter != null) {
            layoutLogFilter.setVisibility(View.GONE);
        }
        if (tvLogFilterStatus != null) {
            tvLogFilterStatus.setText("");
        }
        applyFilterKeyword();
        hideKeyboard();
    }

    private void toggleFilterBar() {
        if (layoutLogFilter == null) {
            return;
        }
        if (layoutLogFilter.getVisibility() == View.VISIBLE) {
            layoutLogFilter.setVisibility(View.GONE);
            hideKeyboard();
            return;
        }
        layoutLogFilter.setVisibility(View.VISIBLE);
        etLogFilter.setText(filterKeyword);
        etLogFilter.requestFocus();
        etLogFilter.postDelayed(() -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(etLogFilter, InputMethodManager.SHOW_IMPLICIT);
            }
        }, 150);
    }

    private void hideKeyboard() {
        if (etLogFilter == null) {
            return;
        }
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(etLogFilter.getWindowToken(), 0);
        }
        etLogFilter.clearFocus();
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
        ensureBaseConfigLoaded();
        IntegerModelField field = BaseModel.getLogAutoScrollSeconds();
        Integer value = field == null ? null : field.getValue();
        return value == null ? 0 : Math.max(0, value);
    }

    /** 读取账号配置里的记录页字体缩放，0=未设置。 */
    private int getSavedTextZoom() {
        ensureBaseConfigLoaded();
        IntegerModelField field = BaseModel.getLogViewerTextZoom();
        Integer value = field == null ? null : field.getValue();
        return value == null ? 0 : value;
    }

    /** 尚未加载配置时按当前账号初始化一次模型与配置。 */
    private void ensureBaseConfigLoaded() {
        if (BaseModel.getLogAutoScrollSeconds() != null && BaseModel.getLogViewerTextZoom() != null) {
            return;
        }
        String uid = UserIdMap.getCurrentUid();
        try {
            Model.initAllModel();
            // 没有当前账号时跳过加载，避免记录页产生误导性的“加载配置: 默认”日志
            if (uid != null && !uid.isEmpty()) {
                ConfigV2.load(uid);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        MenuItem filterItem = menu.add(0, 9, 0, R.string.log_filter);
        filterItem.setIcon(R.drawable.ic_menu_search);
        filterItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, 1, 1, getString(R.string.export_file));
        if (canClear) {
            menu.add(0, 2, 2, getString(R.string.clear_file));
        }
        menu.add(0, 3, 3, getString(R.string.open_with_other_browser));
        menu.add(0, 4, 4, getString(R.string.copy_the_url));
        menu.add(0, 5, 5, getString(R.string.scroll_to_top));
        menu.add(0, 6, 6, getString(R.string.scroll_to_bottom));
        menu.add(0, 7, 7, getString(R.string.zoom_out_font));
        menu.add(0, 8, 8, getString(R.string.zoom_in_font));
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

            case 7:
                changeTextZoom(-TEXT_ZOOM_STEP);
                break;

            case 8:
                changeTextZoom(TEXT_ZOOM_STEP);
                break;

            case 9:
                toggleFilterBar();
                break;
        }
        return true;
    }

    private void changeTextZoom(int delta) {
        if (textZoom <= 0) {
            int saved = getSavedTextZoom();
            textZoom = saved > 0 ? saved : 100;
        }
        int next = Math.max(TEXT_ZOOM_MIN, Math.min(TEXT_ZOOM_MAX, textZoom + delta));
        if (next == textZoom) {
            return;
        }
        textZoom = next;
        applyTextZoom();
        ensureBaseConfigLoaded();
        IntegerModelField field = BaseModel.getLogViewerTextZoom();
        if (field != null) {
            field.setValue(textZoom);
            String uid = UserIdMap.getCurrentUid();
            if (uid != null && !uid.isEmpty()) {
                ConfigV2.save(uid, false);
            }
        }
    }
}
