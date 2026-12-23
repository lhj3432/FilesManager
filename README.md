# 文件 · FilesManager

一款基于 [Material Files](https://github.com/zhanghai/MaterialFiles) 深度定制的 Android **本地文件管理器**
- 移除了全部网络存储与服务端功能，只保留本地与 root 文件管理
- 增加简易的编辑图片功能(涂鸦、文字、马赛克、裁剪、旋转、缩放与撤销等)
- 并对 root / Shizuku 授权流程做了持久化优化

---

| 项目 | 值 |
| --- | --- |
| 应用名 | 文件 |
| 包名 | `com.files.manager` |
| 版本 | `1.0.4`（versionCode `5`） |
| 最低系统 | Android 6.0（API 23） |
| 编译 / 目标 SDK | 37 |
| 支持 ABI | `arm64-v8a` |
| 开源许可 | GPL-3.0（见 [LICENSE](LICENSE)） |

## 下载与安装

前往 [Releases](https://github.com/lhj3432/FilesManager/releases) 下载最新版 APK。

> ⚠️ 当前 versionCode 为 `5`，可由 `1.0.0 (1)` 至 `1.0.3 (4)` 直接覆盖升级；若设备曾安装过 versionCode 更高的早期测试包，覆盖安装会提示 `INSTALL_FAILED_VERSION_DOWNGRADE`，请先卸载旧版。
>
> 首次打开需在系统弹窗中授予「所有文件访问权限」；否则可以进入界面但读不到目录内容。

---

## 功能

- **本地文件管理**：面包屑导航、多选、复制 / 移动 / 删除 / 重命名、新建文件与文件夹、搜索、排序、书签、压缩与解压、文件属性（实际路径、符号链接、权限与 SELinux 上下文）。
- **Root 访问**：`libsu (su，真 root) → Shizuku 13.1.5` 两级后端，优先使用真 root 以访问 `/data` 等系统私有目录；无 root 时回退 Shizuku。可在设置中切换 root 访问策略（普通访问 / 自动 / 仅 root）。
- **授权状态记忆**：授权成功后持久化记住所用后端；冷启动走「信任路径」直接建立连接，不再重复弹出授权框。当权限被撤销、Shizuku 停服、`su` 失效或绑定失败时，自动清除记忆并回退到完整流程重新检测与申请，成功后重新记忆；若后续具备真 root 条件，会把记忆的 Shizuku 后端自动升级为 libsu。
- **图片编辑**：在图片查看器右上角菜单选择「编辑」，可对 JPG / PNG / WebP 图片进行涂鸦、文字、马赛克、裁剪与旋转；完成后**不覆盖原图**，在原目录另存为 `原文件名-fix.扩展名`（扩展名与原图一致，重名时自动追加序号）。保存经应用自身的文件写入通道，root / Shizuku 后端同样可用。
- **外观**：夜间模式（含纯黑模式）。
- **底层实现**：基于 Linux 系统调用（JNI）而非解析 `ls` 输出，支持符号链接、文件权限与 SELinux 上下文。
- **隐私**：不联网、不含任何统计或崩溃上报 SDK、不收集数据。

## 相对上游的改动

**移除的功能**

- 全部网络存储：FTP / SFTP / SMB / WebDAV provider、添加服务器界面、FTP 服务端，以及相关依赖与设置项。
- 设置中的「质感设计（Material Design 3）」开关、「读取远程文件以显示缩略图」开关。
- 菜单项「在终端中打开」。
- 关于页的「作者」「许可证」区域，以及指向原作者、Google Play、F-Droid、Transifex 的链接。
- Firebase / Crashlytics（NONFREE）整套构建代码。

**修复与定制**

- 修复改包名后 `jni/syscall.c` 中残留旧包名 JNI 类路径与静态注册函数名导致的**启动闪退**；同步 `proguard-rules.pro` 的防混淆规则；为应用初始化器加入逐项异常隔离。
- 补齐并强化存储权限检查（`MANAGE_EXTERNAL_STORAGE` 与 `READ/WRITE_EXTERNAL_STORAGE`）。
- 应用名改为「文件」，包名改为 `com.files.manager`，源码目录、AIDL 包名、Manifest 组件与所有界面 id 同步；「在 GitHub 上查看」指向本仓库。
- 版本号设为 `1.0.4 (5)`。
- 内置图片编辑器：移植 [Imaging](https://github.com/minetsh/Imaging) 的编辑核心（不含相册选图器 / Fresco），入口放在图片查看器右上角菜单；解码上限提升至 4096 px、按扩展名保持 PNG / WebP / JPEG 格式；编辑结果另存到原图片目录，文件名为 `原文件名-fix`、扩展名与原图一致，不覆盖原图，同名时自动追加 `-1` / `-2` 序号，写入失败会清理半成品文件。
- 修复图片编辑器启动即崩溃（表现为跳回文件列表）：应用全局 Activity 生命周期校验原本要求所有 Activity 继承 `AppActivity`，已对第三方普通 Activity 放行；并对启动异常做兜底提示。
- 精简本地化资源，仅保留默认语言与简体 / 繁体中文，安装包体积显著减小。
- 图片编辑临时文件改用 `File.createTempFile` 生成，避免同毫秒命名冲突；应用启动时自动清理上次进程被杀遗留的 `image_edit_*` 临时文件。
- 低风险清理：移除无引用字符串 / drawable / color 资源、FTP 残留 prefs、冗余依赖声明与 proguard 重复规则，删除不参与构建的 `art` / `mime` / `utils` 辅助素材目录。
- 修复 `/data/` 目录无法访问：原授权流程在 Shizuku 可用时优先走 Shizuku，而 Shizuku 以普通 shell UID 启动时无权限列出 `/data` 等系统目录；改为优先 libsu 真 root 后端、失败再回退 Shizuku，并在已记忆 Shizuku 且 `su` 可用时自动升级后端。
- 真 root 获取失败快速回退：libsu 授权/绑定超时从 15 秒缩短为 1 秒，且已记忆的 libsu 失效后不再重复尝试，直接回退 Shizuku；Shizuku 服务绑定仍保留 15 秒超时。

## 权限说明

| 权限 | 用途 |
| --- | --- |
| `MANAGE_EXTERNAL_STORAGE` | 所有文件访问权限，读写共享存储必需 |
| `READ/WRITE_EXTERNAL_STORAGE`（maxSdk 32） | 兼容旧系统 |
| `moe.shizuku.manager.permission.API_V23` | 使用 Shizuku 作为 root 后端时由库注入 |

应用不含任何统计、崩溃上报或数据外传代码。

---

## 从源码构建

要求：JDK 21、Android SDK（platform 37、build-tools 37、NDK r30、CMake）、Git。

```bash
git clone https://github.com/lhj3432/FilesManager.git
cd FilesManager

# 1) 配置本机 SDK 路径
echo "sdk.dir=/path/to/your/Android/sdk" > local.properties

# 2) 配置 release 签名
#    也可改用同名环境变量：STORE_FILE / STORE_PASSWORD / KEY_ALIAS / KEY_PASSWORD
cp signing.properties.example signing.properties
#    编辑 signing.properties，填写 storeFile / storePassword / keyAlias / keyPassword

./gradlew assembleRelease
```

产物：`app/build/outputs/apk/release/app-release.apk`（仅 `arm64-v8a`）。

仅调试时可跳过签名配置：`./gradlew assembleDebug`。

> `local.properties`、`signing.properties` 与 `*.jks` 均已在 `.gitignore` 中排除，请勿提交签名密钥。

## 开源许可与来源

本项目基于 [Material Files](https://github.com/zhanghai/MaterialFiles)（Copyright © Hai Zhang，GPL-3.0）修改，依照 GPL-3.0 继续开源，许可证原文见 [LICENSE](LICENSE)。

图片编辑功能参考 [Imaging](https://github.com/minetsh/Imaging)（Copyright © felix / minetsh）的编辑器核心，已去掉其相册选图器与 Fresco 依赖。可按 GPL-3.0 兼容方式重写该部分。

- 上游：https://github.com/zhanghai/MaterialFiles
- 图片编辑参考：https://github.com/minetsh/Imaging
- 本仓库：https://github.com/lhj3432/FilesManager
