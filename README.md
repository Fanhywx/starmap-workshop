# 星图地图工坊

一个基于种子（seed）的程序化地图生成器：地形、海陆比、离散度可调，
自动生成等高线、海岸线、按地势/河流划分的国界、河流、山脉、城市与标注，
支持导出 PNG 与保存/加载 JSON 工程。

包含两个版本：

| 目录 | 平台 | 说明 |
| --- | --- | --- |
| `android/` | Android 8.0+ (arm64) | 手机 App，源码 + 资源 + 构建脚本 |
| `desktop/` | Windows / Linux / macOS (Java 8+) | 桌面版，源码 + 预编译 `release/MapMaker.jar` |

> 本项目是独立重新实现，与「小森邻 OCity」无关，也不是其代码的拷贝。

## 功能

- **种子生成**：相同种子 + 相同参数 = 完全相同的地图
- **地图尺寸**：宽/高按公里输入，可到行星尺度（40075 km ≈ 地球周长）
- **海陆比**：海洋占比 15%–92%，按高度场分位数精确控制（地球约 71%）
- **离散度**：0 = 少数整块大陆，100% = 满图碎岛
- **地形**：高频 fBm + w×低频 fBm（离散度控制权重与频率），按宽高比做各向同性校正
- **等高线 / 海岸线**：Marching Squares，每 5 条加粗为计曲线
- **国界**：地势加权多源 Dijkstra（山脉为屏障）+ 河流吸附（边界沿河走）
- **地名**：城市、国名（不重复）、区域标注
- **导出**：PNG（Android 存相册 / 桌面 4096px 位图）
- **工程**：JSON 格式（`format: mapmaker`, version 3），含高度场 base64 与全部要素

## 目录结构

```
.
├── README.md
├── .gitignore
├── android/                  Android 版
│   ├── AndroidManifest.xml
│   ├── res/
│   ├── src/com/ocity/mapmaker/
│   │   ├── MainActivity.java   界面、工具栏、生成对话框、导入导出
│   │   └── MapView.java        画布、地形生成、国界/等高线计算、渲染
│   └── build.sh                无 Gradle 的构建脚本（aapt2 + javac + d8 + apksigner）
├── desktop/                  桌面版
│   ├── src/com/ocity/mapmaker/desktop/
│   │   ├── MainFrame.java      主窗口、生成对话框、文件操作
│   │   ├── MapCanvas.java      Swing 画布（平移/缩放/渲染/导出）
│   │   └── MapModel.java       地图模型与生成算法（与 Android 版一致）
│   ├── lib/json.jar            org.json 依赖
│   ├── manifest.txt
│   ├── build.sh / build.bat
│   └── release/
│       ├── MapMaker.jar        预编译，可直接运行（Java 8+）
│       ├── run.bat             Windows 双击启动
│       └── lib/json.jar
└── dist/
    └── 星图地图工坊_v1.6.apk   已签名的 Android 安装包
```

## 桌面版（Windows x86）运行

要求：**Java 8 或更高版本**（JRE 即可）。

- Windows：双击 `desktop/release/run.bat`
- 或命令行：`java -jar desktop/release/MapMaker.jar`

操作：鼠标拖动平移，滚轮缩放；工具栏「生成地图…」可设种子/尺寸/海陆比/离散度；
「导出 PNG…」保存 4096px 长边图片；「保存工程…/打开工程…」读写 JSON。

### 从源码构建桌面版

```bash
cd desktop
./build.sh          # Linux / macOS
build.bat           # Windows（需要 JDK 8+）
```

产物在 `desktop/release/MapMaker.jar`。如需 Windows 原生 exe，可在 Windows 上用 JDK 的
`jpackage` 打包（需要 WiX Toolset）：

```
jpackage --type exe --name MapMaker --input release --main-jar MapMaker.jar \
  --main-class com.ocity.mapmaker.desktop.MainFrame
```

## Android 版构建

需要：`aapt2`、Android SDK `platforms/android-34/android.jar`、`javac`（JDK 8+）、
`d8`（r8.jar）、`apksig.jar`（用于签名）、一个 keystore。

```bash
cd android
ANDROID_JAR=/path/to/android-34/android.jar \
JSON_JAR=/path/to/json.jar \
R8_JAR=/path/to/r8.jar \
APKSIG_JAR=/path/to/apksig.jar \
KEYSTORE=/path/to/key.p12 KEYSTORE_PASS=xxx KEY_ALIAS=xxx \
./build.sh
```

脚本流程：`aapt2 compile` → `aapt2 link` → `javac` → `d8` → 打包 classes.dex → apksig 签名。
`dist/星图地图工坊_v1.6.apk` 是已构建好的安装包（自签名证书）。

## 工程 JSON 格式（version 3）

```
{
  "format": "mapmaker", "version": 3,
  "seed": 992603213,
  "ww": 40075, "wh": 20000,      // 宽高（km）
  "sea": 0.71, "frag": 0.45,     // 海陆比、离散度
  "gw": 512, "gh": 256,          // 高度场网格
  "height": "<base64>",          // GW*GH 字节，0~255 → 0~1 高度
  "states": [[x,y],...],         // 国家种子点（km）
  "cities": [{"x","y","name"},...],
  "labels": [{"x","y","size","text"},...],
  "rivers": [[[x,y],...],...],
  "borders": [...],              // 手绘国界（Android）
  "mountains": [...]
}
```

## 已知限制 / 待办

- 高度场长边固定 512 格，行星尺度下是洲级分辨率；细节可放大后用笔刷补
- 桌面版目前只有生成、平移/缩放、导出、工程存取，**没有手绘笔刷**（Android 版有）
- Android 版没有撤销栈的持久化；桌面版没有撤销
- 国界是「地势加权区域扩散 + 河流吸附」，不是严格的政治边界模型

## 许可

本项目以 MIT 许可开源，见 [LICENSE](LICENSE)。
第三方组件：`desktop/lib/json.jar` 为 [org.json](https://github.com/stleary/JSON-java)（JSON-java
20231013，Public Domain / JSON License），详见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)。

## 构建备注

- 桌面版：`build.bat`（Windows）或 `build.sh`（Linux / macOS）即可，只需要 JDK 8+。
- Android 版：`android/build.sh` 不依赖 Gradle，需要 Android SDK 的 `aapt2`、`platforms/android-34/android.jar`、
  JDK 8+ 以及 build-tools 里的 `r8.jar`、`apksigner.jar`。较旧的 `d8`（R8 8.2.x）在 JDK 21 上会内部报错，
  建议使用 build-tools 34.0.4+ 或 cmdline-tools 自带的新版 `r8.jar`。
- 仓库里的 `dist/星图地图工坊_v1.6.apk` 是自签名安装包，仅供直接安装试用；
  发布正式版本时请换成自己的 keystore 重新 `apksigner sign`。

## 版本

- v1.6（2026-12-28）：生成对话框新增「随机种子」；国名去重、区域标注避让；桌面版首个 release
- v1.5：平移按钮移到笔刷栏第一位并默认选中
- v1.4：离散度 100% 满图碎岛；修正宽高比拉伸
- v1.3：离散度滑条、按陆地连通块分配国家
- v1.2：地势加权国界 + 河流吸附；地图尺寸/海陆比可调
- v1.1：等高线、海岸线、种子生成
- v1.0：随机地形、手绘笔刷、导出 PNG
