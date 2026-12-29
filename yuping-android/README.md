# 羽乒赛务 · 安卓 App（v87）

网页本体在 `app/src/main/assets/index.html`，由 `tools/build_app_html.py` 从 `羽乒赛务-v87.html` 抽取手机屏幕内容生成，App 内不出现左右演示侧栏与手机外框。

## 构建
```bash
# JDK 17 + Android SDK 34 + Gradle 8.2
./gradlew assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

## 本版改动
- versionCode 87 / versionName 1.06，包名沿用 com.courtside.yuping，可覆盖升级（签名需一致）。
- `MiniSyncServer`：请求体上限由 64KB 提到 8MB。整份赛程包实测 38 场约 61KB，60 场就超过 64KB，旧版会截断报文，副机解析失败，表现为「主机上传赛程，副机收不到」。
- 新增 `AndroidHost.copyText`，配对页【复制清单】走系统剪贴板。
- 网页侧同步按会话版本号 rev 生效，避免两台手机时钟差导致副机一直认为“没有更新”。

## 更新网页时
```bash
python3 tools/build_app_html.py ../羽乒赛务-v87.html app/src/main/assets/index.html
```
