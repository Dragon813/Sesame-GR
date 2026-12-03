#!/usr/bin/env python3
"""零依赖审计支付宝三版账号限制/切号资料与项目实现的静态匹配。"""

import argparse
import json
import re
import sys
from pathlib import Path


DISCLAIMER = "静态匹配不等于运行验证，热修复/服务端/其他模块仍需日志或真机。"
JADX = "01_JADX_Java源码/sources"
SECURITY = JADX + "/com/alipay/mobile/framework/service/ext/security"
IMPL = JADX + "/com/alipay/mobile/security/authcenter/service/LoginServiceImpl.java"
BASE_JADX = JADX + "/com/alipay/mobile/security/accountmanager/ui/BaseAccountManagerActivity.java"
BASE07 = "07_常量还原版源码/01-账号页基类-BaseAccountManagerActivity.java"
V2_07 = "07_常量还原版源码/02-账号切换页-AccountManagerV2Activity.java"
HOOK_PATH = "app/src/main/java/io/github/Dragon813/sesame/hook/AccountLimitHook.java"
BRIDGE_PATH = "app/src/main/java/io/github/Dragon813/sesame/hook/AlipayAccountSwitchBridge.java"

VERSIONS = {
    "old": {
        "host_version": "10.6.20.8000",
        "directory": "zfb10.6.20_反编译还原",
        "fields": ("t", "u"),
        "count_field": "d",
        "adapter_base": "07_常量还原版源码/03-账号列表适配器基类-b.a.java",
        "adapter_child": "07_常量还原版源码/04-账号切换适配器-b.b.java",
        "child_class": "b",
        "auto": BASE_JADX,
        "manual": BASE_JADX,
        "success": BASE_JADX,
        "known_classes": (
            "com.alipay.mobile.security.accountmanager.b.a",
            "com.alipay.mobile.security.accountmanager.b.b",
        ),
        "pair": ("u", "t"),
    },
    "mid": {
        "host_version": "10.8.66.8000",
        "directory": "zfb10.8.66_反编译还原",
        "fields": ("l", "m"),
        "count_field": "c",
        "adapter_base": "07_常量还原版源码/03-账号列表适配器基类-k.a.java",
        "adapter_child": "07_常量还原版源码/04-账号切换适配器-k.c.java",
        "child_class": "c",
        "auto": JADX + "/securityappbiz/obf/m/r.java",
        "manual": JADX + "/securityappbiz/obf/f/a.java",
        "success": BASE07,
        "known_classes": ("securityappbiz.obf.k.a", "securityappbiz.obf.k.c"),
        "pair": ("m", "l"),
    },
    "new": {
        "host_version": "12.12.50.8000",
        "directory": "zfb12.12.50_反编译还原",
        "fields": ("l", "m"),
        "count_field": "c",
        "adapter_base": "07_常量还原版源码/03-账号列表适配器基类-l.a.java",
        "adapter_child": "07_常量还原版源码/04-账号切换适配器-l.c.java",
        "child_class": "c",
        "auto": "07_常量还原版源码/07-自动登录任务-o.r.java",
        "manual": "07_常量还原版源码/09-登录UI任务-a0.e.java",
        "success": BASE07,
        "known_classes": ("securityappbiz.obf.l.a", "securityappbiz.obf.l.c"),
        "pair": ("m", "l"),
    },
}

LOGIN_DECL = (
    r"\blogin\s*\(\s*String\s+\w+\s*,\s*String\s+\w+\s*,"
    r"\s*String\s+\w+\s*,\s*String\s+\w+\s*,\s*String\s+\w+\s*,"
    r"\s*boolean\s+\w+\s*,\s*Bundle\s+\w+\s*\)"
)
AUTO_LOGIN_CALL = (
    r"\blogin\s*\(\s*[\w.$]+\.getLogonId\(\)\s*,"
    r"\s*(?:\(String\)\s*)?null\s*,\s*\"switchAccount\"\s*,"
    r"\s*(?:\(String\)\s*)?null\s*,\s*(?:\(String\)\s*)?null\s*,"
    r"\s*true\s*,\s*\w+\s*\)"
)


def make_rule(rule_id, scope, path, description, pattern, **extra):
    rule = {
        "id": rule_id,
        "scope": scope,
        "path": path,
        "description": description,
        "pattern": pattern,
    }
    rule.update(extra)
    return rule


def field_pattern(name):
    return (
        r"\b(?:public|protected)\s+(?:final\s+)?"
        r"(?:List|ArrayList)(?:\s*<[^;=]+>)?\s+" + re.escape(name) + r"\s*;"
    )


def host_rules():
    rules = []

    def add(key, path, name, description, pattern):
        rules.append(make_rule(
            key + "." + name, key, VERSIONS[key]["directory"] + "/" + path,
            description, pattern))

    for key, cfg in VERSIONS.items():
        add(key, SECURITY + "/AccountService.java", "account_service",
            "AccountService.getLoginedAlipayUser",
            r"\bgetLoginedAlipayUser\s*\(\s*\)")
        add(key, SECURITY + "/AuthService.java", "auth_service",
            "AuthService.getUserInfo", r"\bgetUserInfo\s*\(\s*\)")
        add(key, SECURITY + "/LoginService.java", "login_service_7args",
            "LoginService 七参 login(String..., boolean, Bundle)",
            r"public\s+abstract\s+UserLoginResultBiz\s+" + LOGIN_DECL)

        bean = SECURITY + "/bean/UserLoginResultBiz.java"
        add(key, bean, "bean_result_status_field", "resultStatus 字段",
            r"\b(?:private|public|protected)\s+int\s+resultStatus\s*;")
        add(key, bean, "bean_result_status_getter", "getResultStatus",
            r"\bint\s+getResultStatus\s*\(\s*\)")
        add(key, bean, "bean_memo_getter", "getMemo",
            r"\bString\s+getMemo\s*\(\s*\)")
        add(key, bean, "bean_login_flag_field", "loginFlag 字段",
            r"\bboolean\s+loginFlag\s*;")
        add(key, bean, "bean_login_flag_getter",
            "loginFlag 布尔 getter（getLoginFlag 或 JavaBean isLoginFlag）",
            r"\bboolean\s+(?:getLoginFlag|isLoginFlag)\s*\(\s*\)")

        add(key, IMPL, "impl_login_7args", "LoginServiceImpl 七参实现",
            r"public\s+(?:synchronized\s+)?UserLoginResultBiz\s+" + LOGIN_DECL + r"\s*\{")
        add(key, IMPL, "impl_target_uid", "实现读取 targetUid",
            r"bundle\.getString\s*\(\s*\"targetUid\"\s*\)")
        add(key, IMPL, "impl_login_source", "实现写入 loginSource",
            r"map\.put\s*\(\s*\"loginSource\"\s*,\s*str3\s*\)")
        add(key, IMPL, "impl_switch_account", "实现标记 switchAccount",
            r"AUTO_LOGIN_SCENE\s*,\s*\"switchAccount\"")
        add(key, IMPL, "impl_login_broadcast", "实现 sendLoginBroadcast",
            r"\b(?:public|private)\s+void\s+sendLoginBroadcast\s*\(")

        current, pending = cfg["fields"]
        add(key, BASE07, "base_current_field", "Base 当前账号字段 " + current,
            field_pattern(current))
        add(key, BASE07, "base_pending_field", "Base 待删除字段 " + pending,
            field_pattern(pending))
        add(key, BASE07, "base_split_five", "Base 前五个与溢出列表拆分",
            r"if\s*\(\s*i\s*<\s*5\s*\)")

        count_field = cfg["count_field"]
        add(key, cfg["adapter_base"], "adapter_count_field",
            "适配器基类列表字段 " + count_field, field_pattern(count_field))
        add(key, cfg["adapter_base"], "adapter_count_cap",
            "getCount 最多返回 5",
            r"public\s+int\s+getCount\s*\(\s*\)[\s\S]{0,1200}?"
            r"if\s*\(\s*\w+\.size\s*\(\s*\)\s*>=\s*5\s*\)\s*"
            r"\{\s*return\s+5\s*;")
        child = cfg["child_class"]
        add(key, cfg["adapter_child"], "adapter_child_extends",
            "账号页适配器继承基类",
            r"\bclass\s+" + child + r"\s+extends\s+(?:[\w$]+\.)*a\b")
        add(key, cfg["adapter_child"], "adapter_child_uses_list",
            "子适配器读取列表字段 " + count_field,
            r"this\." + count_field + r"\b")
        add(key, V2_07, "v2_set_adapter", "账号切换页 setAdapter",
            r"\.setAdapter\s*\(\s*this\.")

        add(key, cfg["auto"], "auto_target_uid", "自动切号传入 targetUid",
            r"putString\s*\(\s*\"targetUid\"\s*,[\s\S]{0,80}?\.getUserId\s*\(\s*\)")
        add(key, cfg["auto"], "auto_switch_call", "自动切号七参调用及参数顺序",
            AUTO_LOGIN_CALL)
        add(key, cfg["auto"], "auto_success_status", "自动切号判断宿主成功码 1000",
            r"(?:1000\s*!=\s*[\w.$]+\.getResultStatus\s*\(\s*\)|"
            r"[\w.$]+\.getResultStatus\s*\(\s*\)\s*!=\s*1000)")
        add(key, cfg["manual"], "manual_unlock", "手动登录 notifyUnlockLoginApp",
            r"\.notifyUnlockLoginApp\s*\(\s*false\s*,\s*false\s*\)")
        add(key, cfg["manual"], "manual_show_login", "手动登录 showActivityLogin",
            r"\.showActivityLogin\s*\(")
        add(key, cfg["success"], "success_unlock", "成功路径 notifyUnlockLoginApp",
            r"\.notifyUnlockLoginApp\s*\(\s*false\s*,\s*false\s*\)")
        add(key, cfg["success"], "success_home", "成功后回首页 20000001",
            r"\.startApp\s*\([\s\S]{0,250}?\"20000001\"")
    return rules


def project_rules():
    rules = []

    def add(name, description, pattern, path=HOOK_PATH, **extra):
        rules.append(make_rule("project." + name, "project", path, description, pattern, **extra))

    add("runtime.listview_classes", "AbsListView/ListView 双入口",
        r"String\[\]\s+classNames\s*=\s*\{\s*\"android\.widget\.AbsListView\"\s*,"
        r"\s*\"android\.widget\.ListView\"\s*\}")
    add("runtime.set_adapter_reflection", "反射 setAdapter(ListAdapter)",
        r"getDeclaredMethod\s*\(\s*\"setAdapter\"\s*,\s*ListAdapter\.class\s*\)")
    add("runtime.set_adapter_takeover", "setAdapter 后接管账号适配器",
        r"applyFullListToAdapter\s*\(\s*adapter\s*\)")
    add("runtime.full_list_call", "向适配器写入完整列表",
        r"replaceListField\s*\(\s*adapter\s*,\s*field\s*,\s*value\s*,\s*full\s*\)")
    add("runtime.full_list_assign", "非常量字段替换为完整列表副本",
        r"field\.set\s*\(\s*target\s*,\s*new\s+ArrayList<>\s*\(\s*full\s*\)\s*\)")
    add("runtime.final_list_assign", "final 列表清空后回填完整列表",
        r"mutable\.clear\s*\(\s*\)\s*;\s*mutable\.addAll\s*\(\s*full\s*\)\s*;")
    add("runtime.adapter_getcount", "运行时接管适配器 getCount",
        r"hookAdapterGetCount\s*\(\s*adapter\s*,\s*field\s*\)")
    add("runtime.getcount_original_fallback", "找不到列表时不置 0，保留原 getCount",
        r"if\s*\(\s*accounts\s*!=\s*null\s*\)\s*\{\s*"
        r"param\.setResult\s*\(\s*accounts\.size\s*\(\s*\)\s*\)\s*;\s*\}",
        method="hookGetCount", forbidden=r"param\.setResult\s*\(\s*0\s*\)")

    add("bridge.service_prefix", "支付宝安全服务前缀",
        r"SERVICE_PREFIX\s*=\s*\"com\.alipay\.mobile\.framework\.service\.ext\.security\.\"",
        BRIDGE_PATH)
    for service in ("AccountService", "AuthService", "LoginService"):
        add("bridge.service_" + service.lower(), "服务名 " + service,
            r"service\s*\(\s*\"" + service + r"\"\s*\)", BRIDGE_PATH)
    add("bridge.login_reflection", "反射限定 login 且参数总数为 7",
        r"!\"login\"\.equals\s*\(\s*method\.getName\s*\(\s*\)\s*\)\s*"
        r"\|\|\s*types\.length\s*!=\s*7", BRIDGE_PATH)
    add("bridge.reflect_string_0_2", "反射第 1/3 参均为 String",
        r"types\[0\]\s*!=\s*String\.class[\s\S]{0,100}?"
        r"types\[2\]\s*!=\s*String\.class", BRIDGE_PATH)
    add("bridge.reflect_boolean_5", "反射第 6 参为 boolean",
        r"types\[5\]\s*!=\s*Boolean\.TYPE", BRIDGE_PATH)
    add("bridge.reflect_bundle_6", "反射第 7 参为 Bundle",
        r"types\[6\]\s*!=\s*Bundle\.class", BRIDGE_PATH)
    add("bridge.invoke_order", "七参调用顺序及 switchAccount",
        r"login\.invoke\s*\(\s*loginService\s*,\s*loginId\s*,\s*null\s*,"
        r"\s*\"switchAccount\"\s*,\s*null\s*,\s*null\s*,\s*true\s*,\s*bundle\s*\)",
        BRIDGE_PATH)
    add("bridge.target_uid", "Bridge 设置 targetUid",
        r"bundle\.putString\s*\(\s*\"targetUid\"\s*,\s*uid\s*\)", BRIDGE_PATH)
    add("bridge.status_1000", "模块成功状态 1000",
        r"STATUS_SUCCESS\s*=\s*1000\s*;", BRIDGE_PATH)
    add("bridge.status_1014", "模块自己的 STATUS_NEED_RELOGIN=1014（非宿主专项结论）",
        r"STATUS_NEED_RELOGIN\s*=\s*1014\s*;", BRIDGE_PATH)
    return rules


def read_source(path, cache):
    key = str(path)
    if key not in cache:
        try:
            cache[key] = (path.read_text(encoding="utf-8-sig"), None)
        except (OSError, UnicodeError) as exc:
            cache[key] = (None, str(exc))
    return cache[key]


def extract_method(source, name):
    match = re.search(
        r"\bprivate\s+static\s+void\s+" + re.escape(name) + r"\s*\([^)]*\)\s*\{",
        source)
    if not match:
        return None
    opening = source.find("{", match.start(), match.end())
    depth = 0
    for index in range(opening, len(source)):
        if source[index] == "{":
            depth += 1
        elif source[index] == "}":
            depth -= 1
            if depth == 0:
                return source[match.start():index + 1], match.start()
    return None


def evaluate_rules(rules, alipay_root, project_root):
    cache = {}
    results = []
    for rule in rules:
        root = project_root if rule["scope"] == "project" else alipay_root
        full_path = root / rule["path"]
        source, error = read_source(full_path, cache)
        result = dict(rule)
        result.pop("forbidden", None)
        result.pop("method", None)
        result.update({"line": None, "result": False, "error": error})
        if source is not None:
            search_source = source
            offset = 0
            if rule.get("method"):
                block = extract_method(source, rule["method"])
                if block is None:
                    error = "未找到方法 " + rule["method"]
                else:
                    search_source, offset = block
            if error is None:
                match = re.search(rule["pattern"], search_source, re.MULTILINE)
                passed = match is not None
                if passed and rule.get("forbidden"):
                    passed = re.search(rule["forbidden"], search_source) is None
                if match:
                    result["line"] = source.count("\n", 0, offset + match.start()) + 1
                result["result"] = passed
                result["error"] = None
            else:
                result["error"] = error
        results.append(result)
    return results


def parse_hook_arrays(source):
    arrays = {}
    lines = {}
    for name in ("KNOWN_COUNT_CLASSES", "FIELD_PAIRS", "COUNT_LIST_FIELDS"):
        match = re.search(r"\b" + name + r"\s*=\s*\{(.*?)\}\s*;", source, re.DOTALL)
        arrays[name] = re.findall(r'"([^"\n]*)"', match.group(1)) if match else []
        lines[name] = source.count("\n", 0, match.start()) + 1 if match else None
    values = arrays["FIELD_PAIRS"]
    arrays["FIELD_PAIRS"] = list(zip(values[0::2], values[1::2]))
    return arrays, lines


def custom_check(rule_id, description, pattern, passed, line, error=None):
    return {
        "id": rule_id,
        "scope": "project",
        "path": HOOK_PATH,
        "description": description,
        "pattern": pattern,
        "line": line if passed else None,
        "result": bool(passed),
        "error": error,
    }


def audit(alipay_root, project_root):
    alipay_root = Path(alipay_root)
    project_root = Path(project_root)
    results = evaluate_rules(host_rules() + project_rules(), alipay_root, project_root)

    hook_source, hook_error = read_source(project_root / HOOK_PATH, {})
    if hook_source is None:
        arrays = {"KNOWN_COUNT_CLASSES": [], "FIELD_PAIRS": [], "COUNT_LIST_FIELDS": []}
        lines = {"KNOWN_COUNT_CLASSES": None}
    else:
        arrays, lines = parse_hook_arrays(hook_source)
    known = set(arrays["KNOWN_COUNT_CLASSES"])
    pairs = set(arrays["FIELD_PAIRS"])
    count_fields = set(arrays["COUNT_LIST_FIELDS"])

    direct = {}
    for key, cfg in VERSIONS.items():
        direct[key] = (
            set(cfg["known_classes"]).issubset(known)
            and cfg["count_field"] in count_fields
            and cfg["pair"] in pairs
        )

    for key in ("old", "new"):
        cfg = VERSIONS[key]
        detail = "%s + %s + %s/%s" % (
            "/".join(cfg["known_classes"]), cfg["count_field"], *cfg["pair"])
        results.append(custom_check(
            "project." + key + "_direct", key + " 直接字段/类名覆盖", detail,
            direct[key], lines.get("KNOWN_COUNT_CLASSES"), hook_error))
    mid = VERSIONS["mid"]
    mid_fields_ready = mid["count_field"] in count_fields and mid["pair"] in pairs
    results.append(custom_check(
        "project.mid_runtime_mapping",
        "mid c+m/l 已解析；k.a/k.c 的 direct 仅报告，后续补 direct 不失败",
        "securityappbiz.obf.k.a/k.c + c + m/l",
        mid_fields_ready, lines.get("COUNT_LIST_FIELDS"), hook_error))

    runtime_ids = {"project.runtime." + name for name in (
        "listview_classes", "set_adapter_reflection", "set_adapter_takeover",
        "full_list_call", "full_list_assign", "final_list_assign",
        "adapter_getcount", "getcount_original_fallback")}
    runtime = all(item["result"] for item in results if item["id"] in runtime_ids)

    version_reports = {}
    for key, cfg in VERSIONS.items():
        own = [item for item in results if item["scope"] == key]
        version_reports[key] = {
            "host_version": cfg["host_version"],
            "directory": cfg["directory"],
            "passed": sum(item["result"] for item in own),
            "failed": sum(not item["result"] for item in own),
            "direct": direct[key],
            "runtime": runtime,
        }
    project_items = [item for item in results if item["scope"] == "project"]
    return {
        "success": all(item["result"] for item in results),
        "alipay_root": str(alipay_root),
        "project_root": str(project_root),
        "versions": version_reports,
        "project": {
            "passed": sum(item["result"] for item in project_items),
            "failed": sum(not item["result"] for item in project_items),
        },
        "checks": results,
        "disclaimer": DISCLAIMER,
    }


def bool_text(value):
    return "true" if value else "false"


def format_text(report):
    lines = ["支付宝账号限制/切号静态审计", "资料根目录: " + report["alipay_root"]]
    for key, item in report["versions"].items():
        lines.append(
            "%s (%s): 通过 %d，失败 %d；direct=%s；runtime=%s" % (
                key, item["host_version"], item["passed"], item["failed"],
                bool_text(item["direct"]), bool_text(item["runtime"])))
    lines.append("项目匹配: 通过 %d，失败 %d" % (
        report["project"]["passed"], report["project"]["failed"]))
    failures = [item for item in report["checks"] if not item["result"]]
    for item in failures:
        location = item["path"] + (":" + str(item["line"]) if item["line"] else "")
        lines.extend((
            "失败 [%s] %s" % (item["id"], item["description"]),
            "  位置: " + location,
            "  模式: " + item["pattern"],
        ))
        if item["error"]:
            lines.append("  错误: " + item["error"])
    lines.append("结论: " + ("通过" if report["success"] else "失败"))
    lines.append("注意: " + DISCLAIMER)
    return "\n".join(lines) + "\n"


def md(value):
    return str(value).replace("|", "\\|").replace("\n", " ")


def format_markdown(report):
    lines = [
        "# 支付宝账号限制/切号静态审计", "", "> **注意：** " + DISCLAIMER, "",
        "| 范围 | 宿主版本 | 通过 | 失败 | direct | runtime |",
        "|---|---|---:|---:|---|---|",
    ]
    for key, item in report["versions"].items():
        lines.append("| %s | %s | %d | %d | %s | %s |" % (
            key, item["host_version"], item["passed"], item["failed"],
            bool_text(item["direct"]), bool_text(item["runtime"])))
    lines.append("| 项目匹配 | AccountLimitHook / Bridge | %d | %d | - | - |" % (
        report["project"]["passed"], report["project"]["failed"]))
    lines.extend(("", "## 检查矩阵", "", "| 检查项 | 说明 | 结果 | 路径:行 |", "|---|---|---|---|"))
    for item in report["checks"]:
        location = item["path"] + (":" + str(item["line"]) if item["line"] else "")
        lines.append("| `%s` | %s | %s | `%s` |" % (
            md(item["id"]), md(item["description"]),
            "通过" if item["result"] else "失败", md(location)))
    lines.extend(("", "**总结论：%s。**" % ("通过" if report["success"] else "失败"), ""))
    return "\n".join(lines)


def format_json(report):
    return json.dumps(report, ensure_ascii=False, indent=2) + "\n"


def build_parser():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--alipay-root", default="D:/code/Alipay", help="三版反编译资料根目录")
    parser.add_argument("--project-root", default=str(Path(__file__).resolve().parent.parent),
                        help="项目根目录，默认是本脚本上级项目")
    parser.add_argument("--format", choices=("text", "json", "markdown"), default="text")
    parser.add_argument("--output", help="同时以 UTF-8 写入指定文件")
    return parser


def main(argv=None):
    args = build_parser().parse_args(argv)
    for stream in (sys.stdout, sys.stderr):
        try:
            stream.reconfigure(encoding="utf-8")
        except (AttributeError, OSError):
            pass
    report = audit(args.alipay_root, args.project_root)
    rendered = {"text": format_text, "json": format_json,
                "markdown": format_markdown}[args.format](report)
    if args.output:
        try:
            output = Path(args.output)
            output.parent.mkdir(parents=True, exist_ok=True)
            with output.open("w", encoding="utf-8", newline="\n") as handle:
                handle.write(rendered)
        except OSError as exc:
            print("写入报告失败: %s" % exc, file=sys.stderr)
            return 2
    sys.stdout.write(rendered)
    return 0 if report["success"] else 1


if __name__ == "__main__":
    sys.exit(main())
