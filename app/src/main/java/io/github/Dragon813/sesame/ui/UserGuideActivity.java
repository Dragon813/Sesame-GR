package io.github.Dragon813.sesame.ui;

import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import io.github.Dragon813.sesame.R;
import io.github.Dragon813.sesame.util.FileUtil;
import io.github.Dragon813.sesame.util.Log;

/**
 * 使用说明查看页:
 * 读取与 log 目录平级的 使用说明yyyyMMddHHmm.md（APK 内置 assets/使用说明.md 释放时按编译时间重命名）。
 * 文档层级：一级“一、”、二级“（一）”可折叠；三级“1.”与四级“（1）”都按正文普通格式逐行显示，
 * 跟随二级展开收起，不单独折叠。
 * 支持关键词搜索高亮，以及展开/收起各层级。
 */
public class UserGuideActivity extends BaseActivity {

    private WebView webView;
    private View loadingView;
    private boolean pageReady = false;
    private String pendingQuery;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_user_guide);
        setBaseSubtitleTextColor(ContextCompat.getColor(this, R.color.textColorPrimary));

        webView = findViewById(R.id.wv_user_guide);
        loadingView = findViewById(R.id.ll_user_guide_loading);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDefaultTextEncodingName("utf-8");
        webView.setBackgroundColor(ContextCompat.getColor(this, R.color.background));
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                hideLoading();
                pageReady = true;
                if (pendingQuery != null) {
                    String query = pendingQuery;
                    pendingQuery = null;
                    applyQuery(query);
                }
            }
        });

        EditText etSearch = findViewById(R.id.et_user_guide_search);
        TextView btnSearch = findViewById(R.id.btn_user_guide_search);
        TextView btnClear = findViewById(R.id.btn_user_guide_clear);
        btnSearch.setOnClickListener(v -> applyQuery(etSearch.getText().toString()));
        btnClear.setOnClickListener(v -> {
            etSearch.setText("");
            applyQuery("");
        });
        findViewById(R.id.btn_guide_expand_all).setOnClickListener(v -> evaluate("expandAll()"));
        findViewById(R.id.btn_guide_expand_level1).setOnClickListener(v -> evaluate("expandLevel(1)"));
        findViewById(R.id.btn_guide_expand_level2).setOnClickListener(v -> evaluate("expandLevel(2)"));
        findViewById(R.id.btn_guide_collapse_level2).setOnClickListener(v -> evaluate("collapseLevel(2)"));
        findViewById(R.id.btn_guide_collapse_all).setOnClickListener(v -> evaluate("collapseAll()"));
        etSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                applyQuery(etSearch.getText().toString());
                return true;
            }
            return false;
        });

        loadGuide();
    }

    private void loadGuide() {
        // 每次打开前先尝试释放 APK 内置的使用说明, 已存在同编译日期文件时跳过
        try {
            FileUtil.releaseUserGuide(getAssets().open(FileUtil.USER_GUIDE_ASSET_NAME));
        } catch (Throwable ignored) {
        }
        File file = FileUtil.findUserGuideFile();
        String text = null;
        if (file != null) {
            String name = file.getName();
            int dot = name.lastIndexOf('.');
            if (dot > 0) {
                name = name.substring(0, dot);
            }
            setBaseSubtitle(name);
            text = FileUtil.readFromFile(file);
        }
        if (TextUtils.isEmpty(text) || TextUtils.isEmpty(text.trim())) {
            // 外部目录不可写(如未授予所有文件访问权限)时直接读 APK 内置文档, 保证使用说明始终可查看
            text = readAssetText();
            setBaseSubtitle(getString(R.string.user_guide));
        }
        if (TextUtils.isEmpty(text)) {
            showMessage("未找到使用说明文件，请确认已授予存储权限。");
            return;
        }
        try {
            JSONArray data = parseMarkdown(text);
            pageReady = false;
            webView.loadDataWithBaseURL(null, buildHtml(data), "text/html", "UTF-8", null);
        } catch (Exception e) {
            Log.printStackTrace(e);
            showMessage("使用说明解析失败：" + e.getMessage());
        }
    }

    /** 直接读取 APK 内置的 assets/使用说明.md, 不依赖外部存储权限 */
    private String readAssetText() {
        StringBuilder content = new StringBuilder();
        try (InputStream in = getAssets().open(FileUtil.USER_GUIDE_ASSET_NAME);
             BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buffer = new char[4096];
            int len;
            while ((len = reader.read(buffer)) > 0) {
                content.append(buffer, 0, len);
            }
        } catch (Throwable t) {
            Log.printStackTrace(t);
            return null;
        }
        return content.toString();
    }

    /** 用搜索关键词过滤页面内容, 匹配到的文字高亮显示 */
    private void applyQuery(String query) {
        if (webView == null) {
            return;
        }
        if (!pageReady) {
            pendingQuery = query == null ? "" : query;
            return;
        }
        webView.evaluateJavascript("render(" + JSONObject.quote(query == null ? "" : query) + ")", null);
    }

    /** 执行页面内的展开/收起脚本, 页面尚未加载完成时忽略 */
    private void evaluate(String script) {
        if (webView != null && pageReady) {
            webView.evaluateJavascript(script, null);
        }
    }

    private void hideLoading() {
        if (loadingView != null) {
            loadingView.setVisibility(View.GONE);
        }
    }

    private void showMessage(String message) {
        String html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<style>body{margin:0;padding:24px;background:#F4F4F4;color:#666;"
                + "font-family:sans-serif;font-size:15px;line-height:1.7;white-space:pre-wrap;}</style>"
                + "</head><body>" + escapeHtml(message) + "</body></html>";
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
    }

    /**
     * 解析为 [{title, subs:[{title, blocks:[{title, lines:[]}]}]}] 结构:
     * 一级“一、”、二级“（一）”为可折叠节点;
     * 三级“1.”与其下属四级“（1）”及其他行组成一个整体块, 随二级展开时整块显示, 不单独折叠。
     * 同时兼容 Markdown 的“# / ## / ###”。
     */
    private JSONArray parseMarkdown(String text) throws JSONException {
        JSONArray sections = new JSONArray();
        JSONObject section = null;
        JSONObject sub = null;
        JSONObject block = null;
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (isLevel1(line)) {
                section = new JSONObject();
                section.put("title", stripMarkdown(line));
                section.put("subs", new JSONArray());
                sections.put(section);
                sub = null;
                block = null;
            } else if (isLevel2(line)) {
                section = ensureSection(sections, section);
                sub = new JSONObject();
                sub.put("title", stripMarkdown(line));
                sub.put("blocks", new JSONArray());
                section.getJSONArray("subs").put(sub);
                block = null;
            } else if (isLevel3(line)) {
                section = ensureSection(sections, section);
                sub = ensureSub(section, sub);
                block = new JSONObject();
                block.put("title", stripMarkdown(line));
                block.put("lines", new JSONArray());
                sub.getJSONArray("blocks").put(block);
            } else {
                section = ensureSection(sections, section);
                sub = ensureSub(section, sub);
                block = ensureBlock(sub, block);
                block.getJSONArray("lines").put(stripMarkdown(line));
            }
        }
        return sections;
    }

    private JSONObject ensureSection(JSONArray sections, JSONObject section) throws JSONException {
        if (section != null) {
            return section;
        }
        JSONObject created = new JSONObject();
        created.put("title", "");
        created.put("subs", new JSONArray());
        sections.put(created);
        return created;
    }

    private JSONObject ensureSub(JSONObject section, JSONObject sub) throws JSONException {
        if (sub != null) {
            return sub;
        }
        JSONObject created = new JSONObject();
        created.put("title", "");
        created.put("blocks", new JSONArray());
        section.getJSONArray("subs").put(created);
        return created;
    }

    private JSONObject ensureBlock(JSONObject sub, JSONObject block) throws JSONException {
        if (block != null) {
            return block;
        }
        JSONObject created = new JSONObject();
        created.put("title", "");
        created.put("lines", new JSONArray());
        sub.getJSONArray("blocks").put(created);
        return created;
    }

    /** 一级：中文数字 + “、”，或 Markdown 的 “# ” */
    private static boolean isLevel1(String line) {
        if (line.startsWith("# ")) {
            return true;
        }
        int i = 0;
        while (i < line.length() && "一二三四五六七八九十百零〇".indexOf(line.charAt(i)) >= 0) {
            i++;
        }
        return i > 0 && i < line.length() && line.charAt(i) == '、';
    }

    /** 二级：“（一）”，或 Markdown 的 “## ” */
    private static boolean isLevel2(String line) {
        if (line.startsWith("## ")) {
            return true;
        }
        if (line.length() < 3) {
            return false;
        }
        char open = line.charAt(0);
        if (open != '（' && open != '(') {
            return false;
        }
        return "一二三四五六七八九十百零〇".indexOf(line.charAt(1)) >= 0;
    }

    /** 三级：阿拉伯数字 + “.”，或 Markdown 的 “### ”；仅用于把三级与其四级内容归为一个整体块 */
    private static boolean isLevel3(String line) {
        if (line.startsWith("### ")) {
            return true;
        }
        int i = 0;
        while (i < line.length() && Character.isDigit(line.charAt(i))) {
            i++;
        }
        return i > 0 && i < line.length() && line.charAt(i) == '.';
    }

    private static String stripMarkdown(String line) {
        if (line.startsWith("### ")) {
            return line.substring(4).trim();
        }
        if (line.startsWith("## ")) {
            return line.substring(3).trim();
        }
        if (line.startsWith("# ")) {
            return line.substring(2).trim();
        }
        return line;
    }

    private String buildHtml(JSONArray data) {
        // 防止正文中出现 </script> 截断脚本
        String json = data.toString().replace("</", "<\\/");
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<style>"
                + "body{margin:0;padding:10px;background:#F4F4F4;color:#333;"
                + "font-family:-apple-system,'PingFang SC','Microsoft YaHei',sans-serif;font-size:15px;}"
                + ".card{background:#fff;border-radius:8px;margin:0 0 10px;overflow:hidden;"
                + "box-shadow:0 1px 3px rgba(0,0,0,.08);}"
                + ".sec-h{display:flex;align-items:center;padding:12px 14px;font-size:16px;"
                + "font-weight:bold;color:#216EEE;cursor:pointer;}"
                + ".sec-b{display:none;}"
                + ".card.open>.sec-b{display:block;}"
                + ".sub{border-top:1px solid #f0f0f0;}"
                + ".sub-h{display:flex;align-items:center;padding:10px 14px 10px 24px;"
                + "font-weight:bold;color:#333;background:#fafafa;cursor:pointer;}"
                + ".sub-b{display:none;padding:2px 16px 10px 38px;line-height:1.75;color:#555;}"
                + ".sub.open>.sub-b{display:block;}"
                + ".arrow{display:inline-flex;align-items:center;justify-content:center;"
                + "width:16px;height:16px;flex:0 0 16px;margin-right:4px;}"
                + ".arrow::before{content:'';display:block;width:5px;height:5px;"
                + "border-right:2px solid #A8ADB4;border-bottom:2px solid #A8ADB4;"
                + "transform:rotate(-45deg);transition:transform .2s ease,border-color .2s ease;}"
                + ".card.open>.sec-h .arrow::before,.sub.open>.sub-h .arrow::before{"
                + "transform:rotate(45deg);border-color:#216EEE;}"
                + "p{margin:6px 0;}"
                + "mark{background:#ffeb3b;color:#d32f2f;border-radius:2px;padding:0 1px;}"
                + ".empty{text-align:center;color:#999;padding:40px 0;}"
                + ".filter .sec-h,.filter .sub-h{cursor:default;}"
                + "</style></head><body><div id=\"content\"></div>"
                + "<script>var DATA=" + json + ";"
                + "function esc(s){return String(s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');}"
                + "function has(s,q){return s&&String(s).toLowerCase().indexOf(q)>=0;}"
                + "function hl(s,q){var e=esc(s);if(!q)return e;var lower=e.toLowerCase();"
                + "var out='',i=0;while(true){var p=lower.indexOf(q,i);if(p<0){out+=e.substring(i);break;}"
                + "out+=e.substring(i,p)+'<mark>'+e.substring(p,p+q.length)+'</mark>';i=p+q.length;}return out;}"
                + "function lineHtml(line,q){var t=line,b=false;if(t.indexOf('- ')===0){b=true;t=t.substring(2);}"
                + "return '<p>'+(b?'• ':'')+hl(t,q)+'</p>';}"
                + "function blockHtml(block){var body='';"
                + "if(block.title)body+='<p>'+esc(block.title)+'</p>';"
                + "block.lines.forEach(function(l){body+=lineHtml(l,'');});return body;}"
                + "function subBlock(sub){var body='';sub.blocks.forEach(function(b){body+=blockHtml(b);});"
                + "if(!sub.title)return body;"
                + "return '<div class=\"sub\"><div class=\"sub-h\" onclick=\"toggleSub(this)\">"
                + "<span class=\"arrow\"></span><span>'+esc(sub.title)+'</span></div>"
                + "<div class=\"sub-b\">'+body+'</div></div>';}"
                + "function card(sec){var subs='';sec.subs.forEach(function(s){subs+=subBlock(s);});"
                + "return '<div class=\"card\"><div class=\"sec-h\" onclick=\"toggleSec(this)\">"
                + "<span class=\"arrow\"></span><span>'+esc(sec.title)+'</span></div>"
                + "<div class=\"sec-b\">'+subs+'</div></div>';}"
                + "function filterBlock(block,q,force){var tm=force||has(block.title,q),body='';"
                + "if(tm){if(block.title)body+='<p>'+hl(block.title,q)+'</p>';"
                + "block.lines.forEach(function(l){body+=lineHtml(l,q);});return body;}"
                + "block.lines.forEach(function(l){if(has(l,q))body+=lineHtml(l,q);});"
                + "if(body==='')return '';"
                + "return (block.title?'<p>'+hl(block.title,q)+'</p>':'')+body;}"
                + "function filterSub(sub,q,force){var tm=force||has(sub.title,q),body='';"
                + "sub.blocks.forEach(function(b){body+=filterBlock(b,q,tm);});"
                + "if(!tm&&body==='')return '';"
                + "if(!sub.title)return body;"
                + "return '<div class=\"sub open\"><div class=\"sub-h\"><span>'+hl(sub.title,q)+'</span></div>"
                + "<div class=\"sub-b\">'+body+'</div></div>';}"
                + "function filterCard(sec,q){var tm=has(sec.title,q),subs='';"
                + "sec.subs.forEach(function(s){subs+=filterSub(s,q,tm);});"
                + "if(!tm&&subs==='')return '';"
                + "return '<div class=\"card open filter\"><div class=\"sec-h\"><span>'+hl(sec.title,q)+'</span></div>"
                + "<div class=\"sec-b\">'+subs+'</div></div>';}"
                + "function render(query){var q=(query||'').trim(),ql=q.toLowerCase(),html='';"
                + "if(!ql){DATA.forEach(function(sec){html+=card(sec);});}"
                + "else{DATA.forEach(function(sec){html+=filterCard(sec,ql);});"
                + "if(!html)html='<div class=\"empty\">未找到“'+esc(q)+'”相关内容</div>';}"
                + "document.getElementById('content').innerHTML=html;}"
                + "function toggleSec(el){el.parentNode.classList.toggle('open');}"
                + "function toggleSub(el){el.parentNode.classList.toggle('open');}"
                + "function each(list,fn){for(var i=0;i<list.length;i++)fn(list[i]);}"
                + "function expandAll(){"
                + "each(document.querySelectorAll('#content .card'),function(c){c.classList.add('open');});"
                + "each(document.querySelectorAll('#content .sub'),function(s){s.classList.add('open');});}"
                + "function collapseAll(){"
                + "each(document.querySelectorAll('#content .card'),function(c){c.classList.remove('open');});"
                + "each(document.querySelectorAll('#content .sub'),function(s){s.classList.remove('open');});}"
                + "function expandLevel(n){"
                + "if(n>=1){each(document.querySelectorAll('#content .card'),function(c){c.classList.add('open');});}"
                + "if(n>=2){each(document.querySelectorAll('#content .sub'),function(s){s.classList.add('open');});}}"
                + "function collapseLevel(n){"
                + "if(n>=2){each(document.querySelectorAll('#content .sub'),function(s){s.classList.remove('open');});}}"
                + "render('');</script></body></html>";
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
