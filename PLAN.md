# LumiLoc（浮光）重构与迭代开发计划

> 本文档是 `virtual-location` 项目的系统化改造路线图，面向 **Google Antigravity** 分阶段执行。
> **核心原则**：按 Phase 顺序推进；每个 Phase 结束后必须通过 `./gradlew testDebugUnitTest assembleDebug` 编译与单元测试验收，再进入下一阶段。

---

## 0. 全局约定与技术栈决策

### 0.1 产品定位与标识
- **应用名称**：`LumiLoc`（README 与关于页可写作「浮光 · LumiLoc」）
- **目标定位**：轻量、免 SDK 负担的个人与好友自用 Android 位置模拟与轨迹回放工具（后续保留开源可能）。
- **包名规范**：
  - `applicationId` 修改为 `com.guhong.lumiloc`（Android 要求至少两段包名，确保与原版 `com.zcshou.gogogo` 及用户其他 App 共存不冲突）。
  - `namespace` 与 Java 源码包路径暂保持 `com.zcshou.gogogo`（避免全项目移动文件与大面积 `import` 变更带来的合并风险）。

### 0.2 技术栈选型
- **语言**：保持 **纯 Java 11**（不引入 Kotlin，避免双语混编、Gradle 插件膨胀和编译变慢）。
- **视图层**：开启 **ViewBinding**（`buildFeatures { viewBinding = true }`），消除 `findViewById` 空指针与类型强转风险；核心列表从 `ListView + SimpleAdapter` 迁移至 `RecyclerView`。
- **依赖策略**：
  - 彻底移除 `BaiduLBS_Android.jar` 及百度 `.so` / 独立进程服务。
  - 升级 `appcompat`（1.5.1 → 1.7.x）与 `material`（1.7.0 → 1.12.x），移除未使用的 `lifecycle-viewmodel-ktx` 与 `secrets-gradle-plugin`。
- **异步与存储**：保留原生 SQLite，增加轻量的 `AppExecutors`（单线程 I/O 线程池 + 主线程回调）处理数据库与 GPX 读写，不上 Room/RxJava。
- **地图与搜索/路线双轨架构**：
  - **底图**：`osmdroid` + 高德在线瓦片（国内）+ OSM 标准瓦片（海外备选），100% 免原生 SDK。
  - **搜索/逆地理/路网规划**：使用现有 `OkHttp3` 调用 **高德 Web 服务 REST API**（设置页可选填 Key）。Web 服务 Key **不绑定包名与签名 SHA1**，换包名或用 Expo 签名均不受影响；未填 Key 时自动降级为 Nominatim 搜索 + 直线连点。
- **坐标事实源（Single Source of Truth）**：
  - 全链路（数据库存储、Activity 传参、路线回放、GPX 导出、`ServiceGo` 推送）统一使用 **WGS84**。
  - 仅在 `osmdroid` 渲染高德瓦片时临时转换为 GCJ-02（且仅对中国境内坐标生效）。
- **签名管理（兼容 Expo Keystore）**：
  - Release 签名配置从 `local.properties`（或环境变量）动态读取 `KEYSTORE_FILE`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`，可直接复用 Expo（`eas credentials` 导出）的 `.jks`/`.keystore` 或新建独立 `.jks`。
  - 所有真实 `.jks`/`.keystore` 文件不得提交至 Git。

---

## Phase 1：止血修复、品牌焕新与 APK 极致瘦身（P0）

**阶段目标**：解决当前工作区 XML 与 Java 不匹配导致的崩溃，彻底剥离百度残留与高危权限，完成 `LumiLoc` 品牌与外部签名配置，得到一个可稳定编译、安装、运行的新基线版本。

### Task 1.1：修复工作区 UI 断层并启用 ViewBinding
- **涉及文件**：
  - `app/build.gradle`
  - `app/src/main/java/com/zcshou/gogogo/MainActivity.java`
  - `app/src/main/res/layout/main_content.xml`
  - `app/src/main/res/layout/main_map.xml`
  - `app/src/main/java/com/zcshou/utils/MapMarkerFactory.java`
- **具体要求**：
  1. 在 `app/build.gradle` 的 `buildFeatures` 中开启 `viewBinding = true`。
  2. 对齐 `MainActivity` 与新版 `main_content.xml` / `main_map.xml`：
     - 移除对已删除视图 `R.id.toolbar`、`R.id.RadioGroupMapType`、`R.id.search_history_linear` 的引用。
     - 修正类型：`settings_page_container` 为 `LinearLayout`（将 `FragmentSettings` 挂载到内层的 `R.id.settings_fragment_host`），`search_linear` 为 `MaterialCardView`，`btn_speed_walk/run/bike` 为 `TextView` 分段选择器。
     - 绑定顶部悬浮搜索胶囊：`btn_open_drawer` 打开侧滑栏，`et_map_search` 响应软键盘 `IME_ACTION_SEARCH` 触发搜索，`tv_top_status_pill` 实时切换待机/运行样式（`bg_pill_status_idle` / `bg_pill_status_active`）。
     - 绑定右侧按钮：`btn_map_layer` 切换标准/卫星（及后续 OSM）图层，`btn_copy_coords` 一键复制当前选点 WGS84 坐标。
     - 绑定路线卡片新控件：`tv_route_nodes`、`tv_route_dist`、`tv_route_eta`、`tv_route_live_telemetry`、`progress_route`、`tv_follow_camera`、`btn_route_stop`。
  3. 接入 `MapMarkerFactory.createWaypointMarker(...)` 绘制“起 / 2 / 3 / 终”编号节点图标，并在 `MainActivity` 绑定 `ServiceGo.LocationUpdateListener` 实时更新地图蓝点/方向指示与遥测进度条（注意切回主线程 `runOnUiThread` 更新 UI，并在 `onDestroy` / 解绑时置空监听器）。

### Task 1.2：彻底清理百度 SDK 残留与无用高危权限
- **涉及文件**：
  - `app/libs/BaiduLBS_Android.jar`（删除）
  - `app/libs/arm64-v8a/` 下百度相关 `.so`（核对后删除）
  - `app/build.gradle`、`build.gradle`
  - `app/src/main/AndroidManifest.xml`
- **具体要求**：
  1. 删除 `BaiduLBS_Android.jar` 及 `app/build.gradle` 中对应的 `implementation files('libs/BaiduLBS_Android.jar')`；检查并清理 `app/libs/arm64-v8a/` 中仅归属百度 SDK 的 `.so` 文件。
  2. 移除未使用的 `secrets-gradle-plugin` 插件声明与依赖。
  3. 清理 `AndroidManifest.xml`：
     - 删除 `com.baidu.location.f` 远程服务与 `<uses-library android:name="org.apache.http.legacy" .../>`。
     - 删除无用/高危权限：`MOUNT_UNMOUNT_FILESYSTEMS`、`READ_LOGS`、`WRITE_SETTINGS`、`READ_PHONE_STATE`、`REPLACE_EXISTING_PACKAGE`、`REQUEST_INSTALL_PACKAGES`、`DOWNLOAD_WITHOUT_NOTIFICATION`、`READ_EXTERNAL_STORAGE`、`CHANGE_WIFI_STATE`，以及 `<application>` 上的 `android:requestLegacyExternalStorage="true"`。
     - 删除 `<application>` 上无效的 `android:launchMode="singleInstance"`；将 `MainActivity` 的 `launchMode` 从 `singleInstance` 改为 `singleTask`（避免部分 Android 系统上 `registerForActivityResult` 提前收到 `RESULT_CANCELED`）。

### Task 1.3：品牌更名、包名迁移与外部签名配置
- **涉及文件**：
  - `app/build.gradle`
  - `app/src/main/res/values/strings.xml`（及英文资源文件）
  - `.gitignore`
  - `local.properties.example`（新增示例模板）
- **具体要求**：
  1. `app/build.gradle` 中将 `applicationId` 改为 `"com.guhong.lumiloc"`，输出 APK 文件名改为 `LumiLoc_${versionName}_arm64-v8a_${buildType}.apk`。
  2. 将 `app_name` 及相关硬编码的 `GoGoGo` 名称统一更新为 `LumiLoc`（保留合理的开源致谢说明）。
  3. 改造 `signingConfigs.release`：优先读取 `local.properties`（或环境变量）中的 `KEYSTORE_FILE`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`；若未配置则回退使用 debug 签名，避免在无私有 keystore 时阻断本地构建。
  4. 新增 `local.properties.example` 说明如何填入 Expo 导出的 `.jks` 或自建 `.jks` 路径与密码；在 `.gitignore` 中补充 `*.jks`、`*.keystore`（如后续准备开源，需另行清理旧的 `keystore/GoGoGo.jks`）。

### Task 1.4：修复 `WelcomeActivity` 离线阻塞与权限回调越界
- **涉及文件**：
  - `app/src/main/java/com/zcshou/gogogo/WelcomeActivity.java`
- **具体要求**：
  1. 移除 `startMainActivity()` 中强制拦截无网络的 `isNetworkAvailable` 检查（允许离线使用缓存地图或坐标输入模拟）。
  2. 修复 `onRequestPermissionsResult`：按 `grantResults.length` 遍历而非 `ReqPermissions.size()`，且当 `grantResults.length == 0` 时安全返回，防止用户取消弹窗时抛出 `ArrayIndexOutOfBoundsException`。
  3. 将 `preferences`、`isPermission`、`ReqPermissions` 从 `static` 改为实例字段，消除静态状态残留。

### Phase 1 验收标准
- `./gradlew assembleDebug` 编译零报错，APK 体积明显缩小（剥离 6.7 MB 百度 JAR）。
- 安装后应用名为 `LumiLoc`，包名为 `com.guhong.lumiloc`，冷启动进入主界面、切换 3 个 Tab、点击地图选点、添加路线节点、切换图层均无崩溃。

---

## Phase 2：核心定位模拟引擎与防闪回重构（P0 / P1）

**阶段目标**：解决“切暗黑模式/划后台杀服务”“改设置引发定位闪回”“路线暂停无法续播”“海外偏移”“摇杆停速与泄漏”五大核心痛点，提升模拟定位的稳定性和拟真度。

### Task 2.1：`ServiceGo` 生命周期与 `MainActivity` 解耦
- **涉及文件**：
  - `app/src/main/java/com/zcshou/gogogo/MainActivity.java`
  - `app/src/main/java/com/zcshou/service/ServiceGo.java`
- **具体要求**：
  1. **移除 `MainActivity.onDestroy()` 中的 `stopService(ServiceGo)` 调用**：仅执行 `unbindService(mConnection)` 并注销 `LocationUpdateListener`，保证旋转屏幕、切换深色模式（`AppCompatDelegate.setDefaultNightMode`）或划掉最近任务时，前台模拟服务持续存活。
  2. 在 `ServiceGo` 中维护 `public static volatile boolean isRunning()` 状态标志；`MainActivity` 在 `onStart()`/`onResume()` 时若检测到服务正在运行，自动 `bindService` 并恢复 UI 运行态与当前坐标/路线进度。
  3. 在前台服务通知栏新增「停止模拟」Action 按钮，用户无需打开 App 即可一键安全停止服务。

### Task 2.2：消除配置变更引发的 Provider 重建闪回
- **涉及文件**：
  - `app/src/main/java/com/zcshou/service/ServiceGo.java`
- **具体要求**：
  1. 改造 `mPrefListener`：判断变化的 `key`。
  2. 仅当 `key` 为 `setting_gps_enabled`、`setting_network_enabled` 或 `setting_fused_enabled` 时，才单独增删对应的那一个 Provider，绝不触碰其他正在工作的 Provider。
  3. 修改速度、精度、更新间隔、随机偏移、暗黑模式等参数时，仅热更新内存配置，不触发 `reconfigureProviders()`。

### Task 2.3：非阻塞调度与线程安全重构
- **涉及文件**：
  - `app/src/main/java/com/zcshou/service/ServiceGo.java`
- **具体要求**：
  1. 去掉 `handleMessage` 中的 `Thread.sleep(mUpdateIntervalMs)`，改为基于 `mLocHandler.sendEmptyMessageDelayed(HANDLER_MSG_ID, mUpdateIntervalMs)` 的非阻塞循环；`setPosition()` 时可立即触发一次推送并重新调度。
  2. 记录上一次步进时间戳 `mLastTickElapsedMs = SystemClock.elapsedRealtime()`，按真实 `dt`（做合理上限钳制，如 `<= 2.0s`）推进路线距离，消除线程调度延迟导致的累计时间漂移。
  3. 对跨线程共享的模拟状态（`mCurLat/Lng/Alt/Bea/Speed` 与配置参数）统一使用 `volatile` 或封装为受单一锁保护的 `MockState` 对象。

### Task 2.4：路线回放与悬浮摇杆 Bug 修复 + 拟真增强
- **涉及文件**：
  - `app/src/main/java/com/zcshou/gogogo/MainActivity.java`
  - `app/src/main/java/com/zcshou/service/ServiceGo.java`
  - `app/src/main/java/com/zcshou/joystick/JoyStick.java`
- **具体要求**：
  1. **修复路线暂停/续播**：在 `ServiceGoBinder` 中暴露 `isRoutePaused()` / `hasActiveRoute()`，点击「继续移动」时调用 `mServiceBinder.resumeRoute()` 而非重新 `startRoute()`；仅在路线已结束、被修改或首次启动时才从头开始。
  2. **修复摇杆缺陷**：
     - 在 `JoyStick.destroy()` 中显式调用 `mTimer.cancel()` 并置空监听器，防止服务停止后定时器泄漏。
     - 修复 `DivGo` 整数除法 `(double)(DivGo / 1000)` → `(DivGo / 1000.0)`，并将步进间隔缩短至 `250ms~500ms` 提升移动平滑度。
     - 摇杆归零（`r <= 0`）时通知 `ServiceGo` 将 `mSpeed` 置为 `0.0`。
     - 方向角统一归一化到 `[0, 360)`：`((90.0f - (float) mAngle) % 360f + 360f) % 360f`。
     - 摇杆历史记录在每次切到历史窗口时刷新数据，且直接读取数据模型中的 WGS84 坐标而非截取 `TextView` 字符串。
  3. **拟真度增强**：
     - 路线移动时按当前段进度 `segDist / segLen` 对起点 `a.alt` 与终点 `b.alt` 做线性海拔插值。
     - 将 `getEffectiveCoords()` 中的每帧独立白噪声升级为 **平滑随机游走（带均值回归阻尼）**，避免静止时坐标每 500ms 大幅来回横跳。

### Task 2.5：坐标系与历史记录统一 WGS84 唯一事实源
- **涉及文件**：
  - `app/src/main/java/com/zcshou/utils/MapUtils.java`
  - `app/src/main/java/com/zcshou/utils/MapTileSources.java`
  - `app/src/main/java/com/zcshou/gogogo/HistoryActivity.java`
  - `app/src/main/java/com/zcshou/gogogo/MainActivity.java`
- **具体要求**：
  1. 恢复 `MapUtils.out_of_china(lng, lat)` 边界判断，境外坐标在 `wgs2gcj` / `gcj02towgs84` 中原样返回，不再产生偏移。
  2. 在 `MapTileSources` 中补充 `OSM_STANDARD` 图层作为海外/备用图层。
  3. 改造 `HistoryActivity` 点击逻辑：直接读取记录中的 `KEY_WGS_LAT` / `KEY_WGS_LNG`（不再解析 `BDLatLngText`），并**移除 `HistoryActivity.randomOffset()`**（避免与 `ServiceGo` 的实时随机偏移叠加造成双重偏移）。

### Phase 2 验收标准
- 开启模拟后，在设置页切换深色模式、修改步行速度或划掉 App 卡片，模拟定位持续运行且无闪回。
- 路线暂停后点击「继续移动」能从断点无缝续播。
- 选点北京与东京两个坐标，北京正确对齐高德底图，东京无数百米偏移。

---

## Phase 3：架构解耦、异步 I/O 与高德 Web 服务 Key 能力（P1）

**阶段目标**：拆解 `MainActivity` 消除静态泄漏，将数据库和 GPX 操作移出主线程，并落地“默认免 Key + 可选高德 Web 服务 REST API Key”双轨搜索与路网规划能力。

### Task 3.1：拆解 `MainActivity` 与消除 `sInstance`
- **涉及文件**：
  - `app/src/main/java/com/zcshou/gogogo/MainActivity.java`
  - `app/src/main/java/com/zcshou/gogogo/HistoryActivity.java`
  - 新增 `com/zcshou/map/MapOverlayManager.java`（统一管理单点标点、路线节点/折线、实时移动蓝点与视角跟随）
- **具体要求**：
  1. 删除 `MainActivity.sInstance` 及 `MainActivity.showLocation(...)`。
  2. `HistoryActivity` 改为通过 `setResult(RESULT_OK, intent)` 返回选中的 `WGS84` 经纬度与名称，`MainActivity` 用 `ActivityResultLauncher` 接收并定位（与 `RouteActivity` 交互保持完全一致）。
  3. 将地图 Overlay 渲染、标点更新、轨迹重绘逻辑抽离到 `MapOverlayManager`，把 `MainActivity` 瘦身至 500 行以内的清晰协调层。

### Task 3.2：异步线程池、`RecyclerView` 与健壮 GPX 解析
- **涉及文件**：
  - 新增 `com/zcshou/utils/AppExecutors.java`
  - `app/src/main/java/com/zcshou/utils/GpxUtils.java`
  - `app/src/main/java/com/zcshou/gogogo/HistoryActivity.java`
  - `app/src/main/java/com/zcshou/gogogo/RouteActivity.java`
- **具体要求**：
  1. 引入 `AppExecutors`（单线程 `diskIO` + `mainThread` Handler），将 `HistoryActivity`、`RouteActivity`、搜索历史的数据库读写以及 GPX 文件导入/导出全部切到后台线程执行。
  2. 使用 Android 原生 `XmlPullParser` 重写 `GpxUtils.parseGpx(...)`，流式解析 `<trkpt>` / `<rtept>` / `<wpt>`，校验经纬度范围（`[-90, 90]`、`[-180, 180]`），防大文件卡顿与正则解析失败。
  3. 将 `HistoryActivity`、`RouteActivity` 与搜索结果列表从 `ListView + SimpleAdapter` 迁移为 `RecyclerView + ListAdapter`。

### Task 3.3：双轨搜索、逆地理编码与道路吸附规划（高德 Web Key）
- **涉及文件**：
  - `app/src/main/res/xml/preferences_main.xml`、`FragmentSettings.java`
  - 新增 `com/zcshou/network/LocationSearchService.java`
  - 新增 `com/zcshou/network/RoutePlanService.java`
  - `app/src/main/java/com/zcshou/gogogo/MainActivity.java`
- **具体要求**：
  1. 在设置页新增 **「高德 Web 服务 API Key」** 配置项（`setting_amap_web_key`，默认为空，支持脱敏摘要显示并附简短说明：“选填，填后解锁国内高精度搜索、选点地址解析与真实道路规划”）。
  2. 统一配置带合理超时（如连接/读取 8 秒）与请求取消机制的 `OkHttpClient`（新搜索发出时取消上一次未完成请求）。
  3. **`LocationSearchService`（POI 搜索 + 逆地理编码）**：
     - **有 Key**：调用高德 Web 服务 `/v3/place/text` 搜索中文 POI（返回 GCJ-02，立即转 WGS84 存入结果）；点击地图选点时异步调用 `/v3/geocode/regeo` 自动回填真实地名。
     - **无 Key**：自动降级为 Nominatim 搜索（更新 User-Agent 为 `LumiLoc/<versionName>`，增加 `accept-language=zh-CN`）。
  4. **`RoutePlanService`（路线规划 / 吸附道路）**：
     - 在路线模式卡片提供「吸附道路」按钮（或开关）：
       - **有 Key**：根据当前速度档位调用高德步行（`/v3/direction/walking`）、骑行（`/v4/direction/bicycling`）或驾车（`/v3/direction/driving`）接口，将起终点/途经点展开为贴合真实道路的加密 WGS84 轨迹点。
       - **无 Key**：保持手动直线连点模式（可选提供 OSRM 公共接口尝试，失败时静默回退直线）。

### Task 3.4：路线节点交互增强
- **涉及文件**：
  - `app/src/main/java/com/zcshou/map/MapOverlayManager.java`
  - `app/src/main/java/com/zcshou/gogogo/MainActivity.java`
- **具体要求**：
  1. 支持长按拖动任意路线节点微调位置并实时重算总距离与 ETA。
  2. 点击已有路线节点弹出气泡/确认操作，支持删除任意中间节点（不再局限于只能撤销最后一个点）。

### Phase 3 验收标准
- 不填高德 Key 时，Nominatim 搜索、历史记录、直线路线、GPX 导入导出全部正常且无主线程卡顿。
- 填入高德 Web 服务 Key 后，中文 POI 搜索秒出结果、地图选点自动显示真实地址、点击「吸附道路」可将两个端点自动规划为真实路网轨迹并正常回放。

---

## Phase 4：体验打磨、测试保障与 README 重写（P2）

**阶段目标**：清理收尾细节，建立纯 JVM 单元测试安全网，重写适合发给朋友看的 `README.md`。

### Task 4.1：补齐核心单元测试
- **涉及文件**：
  - `app/src/test/java/com/zcshou/utils/MapUtilsTest.java`（新增）
  - `app/src/test/java/com/zcshou/utils/RouteAndGpxTest.java`（扩展）
- **具体要求**：
  1. 测试 `MapUtils`：`wgs2gcj` ↔ `gcj02towgs84` 国内坐标往返误差 `< 2m`，境外坐标（东京/纽约/伦敦）原样返回零偏移。
  2. 测试 `RouteUtils`：距离、方位角、球面位移精度与边界（跨 180° 经线、零距离）。
  3. 测试 `GpxUtils`：带命名空间、属性换行、非法坐标、空文件、含 XML 特殊字符的 GPX 解析与导出往返一致性。

### Task 4.2：工程与细节收尾
- **涉及文件**：
  - `app/src/main/java/com/zcshou/gogogo/GoApplication.java`、`FragmentSettings.java`
  - `app/build.gradle`
  - `app/src/main/res/values/strings.xml`、`values-en/strings.xml`
- **具体要求**：
  1. 修复 `setting_log_off` 开关：读取该配置真正控制 XLog 日志级别（关闭时切为 `LogLevel.NONE` 并停止写文件）。
  2. 升级 `appcompat`、`material` 依赖，移除无用的 `lifecycle-viewmodel-ktx`。
  3. 将 Phase 1~3 中新增的硬编码中文字符串抽离到 `strings.xml`，同步补全 `values-en/strings.xml`。

### Task 4.3：重写 `README.md`（面向自用与推荐朋友）
- **涉及文件**：
  - `README.md`
- **具体要求**：
  1. 彻底替换原“影梭 (VirtGO)”及会员/分身等不实内容，围绕 **LumiLoc（浮光）** 真实功能重写。
  2. 包含清晰章节：
     - 简介与核心特性（单点模拟、路线编辑与道路吸附、悬浮摇杆、GPX 导入导出、进阶 GNSS 参数、极简无臃肿 SDK）。
     - 朋友上手指南：安装 APK → 开启开发者选项并选择 `LumiLoc` 为模拟位置应用 → 授予悬浮窗与后台保活权限。
     - 进阶玩法（选配）：3 分钟免费申请高德 Web 服务 Key 并在设置中填入的步骤。
     - 本地构建与签名说明（说明如何通过 `local.properties` 配置自有或 Expo Keystore）。
     - 致谢原开源项目 GoGoGo 与合规使用声明。

### Phase 4 验收标准
- `./gradlew testDebugUnitTest assembleDebug assembleRelease`（在配置好签名后）全部通过。
- `README.md` 内容与实际界面、功能 100% 一致，朋友照着文档即可完成配置与使用。

---

## 给 Antigravity 的执行指令建议

后续在 Antigravity 中逐段推进时，建议每次只派发 **1 个 Task 或 1 个 Phase**，并在提示词中附带：
1. “请严格按照根目录 `PLAN.md` 中的 **Phase X / Task X.Y** 执行，不要擅自扩大范围。”
2. “不要修改无关模块；保持纯 Java 11、WGS84 唯一事实源原则。”
3. “完成后运行 `./gradlew testDebugUnitTest assembleDebug` 验证构建与测试通过，再汇报改动摘要。”
