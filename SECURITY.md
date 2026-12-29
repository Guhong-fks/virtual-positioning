# 安全策略 / Security Policy

## 支持的版本 / Supported Versions

如果您当前使用的是旧版本，请先升级到最新维护版本后再验证问题，新版本可能已经修复相关安全隐患。

If you are using an older version, please update to the latest supported release first, as the issue may already be resolved.

| Version | Supported |
| ------- | ------------------ |
| 2.x (LumiLoc) | :white_check_mark: |
| < 2.0 (Legacy) | :x: |

## 使用与隐私安全提醒 / Privacy & Security Notes

- 请勿在公开 Issue、PR 或分享文件中包含个人敏感位置（如家庭住址）、高德 Web 服务 API Key、`local.properties` 或签名证书（`.jks` / `.keystore`）及其密码。
- Please do not include sensitive personal locations, API keys, `local.properties`, or signing keystores/passwords in public issues, pull requests, or shared logs/GPX files.

## 报告漏洞 / Reporting a Vulnerability

我们非常重视 **LumiLoc（浮光）** 的安全性。如果您发现了任何安全漏洞，请**不要**直接在公开 Issue 中披露，请前往本仓库（https://github.com/Guhong-fks/virtual-positioning ）顶部的 **Security → Advisories → Report a vulnerability** 提交私密漏洞报告。

We take security issues in **LumiLoc** seriously. Please do **not** open a public issue for security vulnerabilities; instead, report them via GitHub Private Vulnerability Reporting under the **Security → Advisories** tab of this repository (https://github.com/Guhong-fks/virtual-positioning).

报告标题建议为 `[SECURITY][LumiLoc] 简短描述`，内容可参考以下格式：

```markdown
### 漏洞描述 / Vulnerability Description

<!-- 请描述安全问题及潜在影响 / Describe the vulnerability and potential impact -->

### 版本信息 / Version Info

- LumiLoc 版本 / LumiLoc Version:
- Android 系统版本 / Android Version:

### 复现步骤 / Steps to Reproduce

1.
2.

### 修复建议 / Suggested Fix (Optional)

<!-- 如有修复思路或补丁欢迎一并说明 / Optional fix suggestion or PR -->
```

收到报告后我们会尽快核查并回复。感谢您帮助提升项目安全性！

We will review and respond as soon as possible. Thank you for helping keep the project safe!
