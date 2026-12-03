import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

import audit_alipay_account_compat as audit


SCRIPT = Path(__file__).with_name("audit_alipay_account_compat.py")


class AuditFixtureTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        base = Path(self.temp.name)
        self.alipay_root = base / "支付宝资料"
        self.project_root = base / "项目"
        self._build_alipay_fixture()
        self._build_project_fixture()

    def _write(self, root, relative, content):
        path = root / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")
        return path

    def _host_write(self, key, relative, content):
        return self._write(
            self.alipay_root / audit.VERSIONS[key]["directory"], relative, content)

    def _build_alipay_fixture(self):
        for key, cfg in audit.VERSIONS.items():
            self._host_write(key, audit.SECURITY + "/AccountService.java", """
                public abstract class AccountService {
                    public abstract java.util.List<UserInfo> getLoginedAlipayUser();
                }
            """)
            self._host_write(key, audit.SECURITY + "/AuthService.java", """
                public abstract class AuthService {
                    public abstract UserInfo getUserInfo();
                    public abstract void notifyUnlockLoginApp(boolean a, boolean b);
                }
            """)
            self._host_write(key, audit.SECURITY + "/LoginService.java", """
                public abstract class LoginService {
                    public abstract UserLoginResultBiz login(String a, String b, String c,
                        String d, String e, boolean f, Bundle bundle);
                }
            """)
            self._host_write(key, audit.SECURITY + "/bean/UserLoginResultBiz.java", """
                public class UserLoginResultBiz {
                    private int resultStatus;
                    private String memo;
                    private boolean loginFlag;
                    public int getResultStatus() { return this.resultStatus; }
                    public String getMemo() { return this.memo; }
                    public boolean isLoginFlag() { return this.loginFlag; }
                }
            """)
            self._host_write(key, audit.IMPL, """
                public class LoginServiceImpl {
                    public synchronized UserLoginResultBiz login(String a, String b, String c,
                            String d, String e, boolean f, Bundle bundle) {
                        bundle.getString("targetUid");
                        map.put("loginSource", str3);
                        map.put(Constants.AUTO_LOGIN_SCENE, "switchAccount");
                        sendLoginBroadcast();
                        return result;
                    }
                    public void sendLoginBroadcast() { }
                }
            """)

            current, pending = cfg["fields"]
            base = """
                public class BaseAccountManagerActivity {
                    public ArrayList %s;
                    public ArrayList %s;
                    public void split(List list) {
                        for (int i = 0; i < list.size(); i++) {
                            if (i < 5) { this.%s.add(list.get(i)); }
                            else { this.%s.add(list.get(i)); }
                        }
                    }
                    public void success() {
                        auth.notifyUnlockLoginApp(false, false);
                        context.startApp(app, "20000001", bundle);
                    }
                }
            """ % (current, pending, current, pending)
            if key == "old":
                base += """
                    class OldLoginFlow {
                        void auto() {
                            bundle.putString("targetUid", userInfo2.getUserId());
                            result = service.login(userInfo2.getLogonId(), null,
                                "switchAccount", null, null, true, bundle);
                            if (result == null || 1000 != result.getResultStatus()) { manual(); }
                        }
                        void manual() {
                            auth.notifyUnlockLoginApp(false, false);
                            auth.showActivityLogin(bundle, null);
                        }
                    }
                """
            self._host_write(key, audit.BASE07, base)
            if key == "old":
                self._host_write(key, audit.BASE_JADX, base)

            count_field = cfg["count_field"]
            self._host_write(key, cfg["adapter_base"], """
                public class a extends BaseAdapter {
                    public List %s;
                    public int getCount() {
                        List list = this.%s;
                        if (list == null) { return 0; }
                        if (list.size() >= 5) { return 5; }
                        return list.size();
                    }
                }
            """ % (count_field, count_field))
            child = cfg["child_class"]
            self._host_write(key, cfg["adapter_child"], """
                public class %s extends a {
                    public Object getItem(int i) { return this.%s.get(i); }
                }
            """ % (child, count_field))
            self._host_write(key, audit.V2_07,
                "class AccountManagerV2Activity { void init() { list.setAdapter(this.h); } }\n")

            if key != "old":
                self._host_write(key, cfg["auto"], """
                    class AutoLoginTask {
                        void run() {
                            bundle.putString("targetUid", userInfo2.getUserId());
                            result = service.login(userInfo2.getLogonId(), (String) null,
                                "switchAccount", (String) null, (String) null, true, bundle);
                            if (result == null || 1000 != result.getResultStatus()) { manual(); }
                        }
                    }
                """)
                self._host_write(key, cfg["manual"], """
                    class ManualLoginTask {
                        void run() {
                            auth.notifyUnlockLoginApp(false, false);
                            auth.showActivityLogin(bundle, null);
                        }
                    }
                """)

    def _build_project_fixture(self):
        self._write(self.project_root, audit.HOOK_PATH, """
            public final class AccountLimitHook {
                private static final String[] KNOWN_COUNT_CLASSES = {
                    "com.alipay.mobile.security.accountmanager.b.a",
                    "com.alipay.mobile.security.accountmanager.b.b",
                    "securityappbiz.obf.l.a", "securityappbiz.obf.l.c"
                };
                private static final String[][] FIELD_PAIRS = {
                    {"mNeedDeleteAccountList", "queryAccountList"},
                    {"m", "l"}, {"u", "t"}
                };
                private static final String[] COUNT_LIST_FIELDS = {
                    "d", "c", "queryAccountList"
                };
                private static void hookListAdapter(ClassLoader classLoader) {
                    String[] classNames = {"android.widget.AbsListView", "android.widget.ListView"};
                    Method setAdapter = clazz.getDeclaredMethod("setAdapter", ListAdapter.class);
                    applyFullListToAdapter(adapter);
                }
                private static void applyFullListToAdapter(Object adapter) {
                    replaceListField(adapter, field, value, full);
                    hookAdapterGetCount(adapter, field);
                }
                private static void replaceListField(Object target, Field field,
                        Object value, List<?> full) {
                    field.set(target, new ArrayList<>(full));
                    mutable.clear();
                    mutable.addAll(full);
                }
                private static void hookGetCount(Method method) {
                    beforeHookedMethod(new XC_MethodHook() {
                        void before() {
                            List<?> accounts = findAccountList(param.thisObject);
                            if (accounts != null) {
                                param.setResult(accounts.size());
                            }
                        }
                    });
                }
            }
        """)
        self._write(self.project_root, audit.BRIDGE_PATH, """
            public final class AlipayAccountSwitchBridge {
                private static final String SERVICE_PREFIX =
                    "com.alipay.mobile.framework.service.ext.security.";
                private static final int STATUS_SUCCESS = 1000;
                private static final int STATUS_NEED_RELOGIN = 1014;
                void accounts() {
                    service("AccountService"); service("AuthService"); service("LoginService");
                }
                private static Method findLoginMethod(Class<?> clazz) {
                    if (!"login".equals(method.getName()) || types.length != 7) { continue; }
                    if (types[0] != String.class || types[2] != String.class
                            || types[5] != Boolean.TYPE || types[6] != Bundle.class) { continue; }
                    return method;
                }
                void switchTo(String uid, String loginId) {
                    bundle.putString("targetUid", uid);
                    result = login.invoke(loginService, loginId, null, "switchAccount",
                        null, null, true, bundle);
                }
            }
        """)

    def _audit(self):
        return audit.audit(self.alipay_root, self.project_root)

    def test_minimal_fixture_passes_and_mid_runtime_is_not_failure(self):
        report = self._audit()
        self.assertTrue(report["success"], audit.format_text(report))
        self.assertTrue(report["versions"]["old"]["direct"])
        self.assertFalse(report["versions"]["mid"]["direct"])
        self.assertTrue(report["versions"]["new"]["direct"])
        for version in report["versions"].values():
            self.assertTrue(version["runtime"])
        self.assertNotIn("project.mid_direct", {item["id"] for item in report["checks"]})

    def test_missing_file_fails_with_relative_utf8_path(self):
        path = self.alipay_root / audit.VERSIONS["old"]["directory"] / (
            audit.SECURITY + "/AccountService.java")
        path.unlink()
        report = self._audit()
        self.assertFalse(report["success"])
        item = next(item for item in report["checks"] if item["id"] == "old.account_service")
        self.assertFalse(item["result"])
        self.assertIsNone(item["line"])
        self.assertIn("zfb10.6.20_反编译还原", item["path"])
        self.assertFalse(Path(item["path"]).is_absolute())

    def test_login_signature_drift_fails(self):
        relative = audit.VERSIONS["mid"]["directory"] + "/" + audit.SECURITY + "/LoginService.java"
        path = self.alipay_root / relative
        source = path.read_text(encoding="utf-8").replace("boolean f, Bundle bundle", "int f, Bundle bundle")
        path.write_text(source, encoding="utf-8")
        report = self._audit()
        item = next(item for item in report["checks"] if item["id"] == "mid.login_service_7args")
        self.assertFalse(item["result"])
        self.assertFalse(report["success"])

    def test_getcount_zero_fallback_fails(self):
        path = self.project_root / audit.HOOK_PATH
        source = path.read_text(encoding="utf-8").replace(
            "if (accounts != null) {", "param.setResult(0);\n if (accounts != null) {")
        path.write_text(source, encoding="utf-8")
        report = self._audit()
        item = next(item for item in report["checks"]
                    if item["id"] == "project.runtime.getcount_original_fallback")
        self.assertFalse(item["result"])
        self.assertFalse(report["versions"]["mid"]["runtime"])
        self.assertFalse(report["success"])

    def test_text_and_markdown_report_coverage(self):
        report = self._audit()
        text = audit.format_text(report)
        markdown = audit.format_markdown(report)
        self.assertIn("mid (10.8.66.8000)", text)
        self.assertIn("direct=false；runtime=true", text)
        self.assertIn("| old | 10.6.20.8000 |", markdown)
        self.assertIn(audit.DISCLAIMER, markdown)
        self.assertIn("STATUS_NEED_RELOGIN=1014", markdown)

    def test_cli_exit_codes_json_and_output(self):
        output = Path(self.temp.name) / "报告.json"

        def run():
            env = dict(os.environ, PYTHONIOENCODING="utf-8")
            return subprocess.run([
                sys.executable, str(SCRIPT), "--alipay-root", str(self.alipay_root),
                "--project-root", str(self.project_root), "--format", "json",
                "--output", str(output),
            ], capture_output=True, text=True, encoding="utf-8", env=env, check=False)

        completed = run()
        self.assertEqual(0, completed.returncode, completed.stdout + completed.stderr)
        payload = json.loads(completed.stdout)
        self.assertTrue(payload["success"])
        self.assertEqual(json.loads(output.read_text(encoding="utf-8"))["checks"], payload["checks"])
        for item in payload["checks"]:
            self.assertLessEqual({"path", "line", "pattern", "result"}, set(item))

        missing = self.alipay_root / audit.VERSIONS["new"]["directory"] / audit.IMPL
        missing.unlink()
        completed = run()
        self.assertNotEqual(0, completed.returncode)
        self.assertFalse(json.loads(completed.stdout)["success"])


if __name__ == "__main__":
    unittest.main()
