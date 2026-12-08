# 19 · 路径与环境的可移植性规范

> 适用范围：`test/` 下的脱机回归测试、`tools/` 下的脚本、任何需要定位 SDK / 仓库 / 构建产物的代码。
>
> 一句话：**代码里不允许出现任何"某台机器上"的绝对路径。**

## 为什么要有这条规范

这个项目早期在 Windows 机器上开发，测试里留下了大量：

```java
String repo = "D:\\project\\Xiaomi-HyperOs-pickup-code-grabber";
String androidJar = "D:\\develop\\android-sdk\\platforms\\android-34\\android.jar";
```

后果是这些测试**只在那台机器上能跑**。换到 Linux / 换台电脑 / CI 上，全部报
`NoSuchFileException`，而且因为测试本身跑不起来，"跑不过"和"跑不了"混在一起，
没人分得清是代码坏了还是环境不对——这类测试逐渐就没人跑了。

后来修这些问题时又犯了一次错：把它们改成

```java
androidJar = "/workspace/work/android-sdk/platforms/android-34/android.jar";
```

**这只是把 A 机器的路径换成了 B 机器的路径**，问题一点没解决，只是换了下一个人踩。
这是本条规范存在的主要原因。

## 正确做法

### 1. android.jar：按标准来源逐级回退

统一走 `test/TestPaths.androidJar()`：

| 顺序 | 来源 | 用途 |
|---|---|---|
| 1 | `-Dhp.android.jar=/path/to/android.jar` | 显式覆盖，排查问题时临时指定 |
| 2 | 环境变量 `ANDROID_JAR` | 同上，脚本里方便 |
| 3 | `ANDROID_HOME` / `ANDROID_SDK_ROOT` | CI 与命令行环境的通用约定 |
| 4 | **`local.properties` 的 `sdk.dir`** | Gradle / Android Studio 自己就用它 |
| — | 都找不到 | **明确报错并给出修复方式**，不猜 |

`local.properties` 是这里的首选理由：

- 它是 Android 官方工具链记录本机 SDK 位置的标准文件；
- 已被 `.gitignore` 忽略，**每台机器各自配置**，不会互相干扰；
- Windows 上会写成 `C\:\\Users\\...`（反斜杠与冒号都被转义），
  `TestPaths` 会自动反转义，跨平台无需改代码。

### 2. 仓库根目录：从工作目录向上找

```java
TestPaths.repo()   // -Dhp.repo > HP_REPO > 向上找 settings.gradle > user.dir
```

不要用 `new File(".")` 或 `Paths.get("")` 直接当仓库根——调用方的工作目录是什么，
结果就是什么。向上找 `settings.gradle` 才是「项目根」的可靠标志。

### 3. 编译产物：沿用 Gradle 的约定路径

```java
TestPaths.appClasses()   // -Dhp.classes > app/build/intermediates/javac/debug/classes
```

## 反例（不要写）

```java
// ✗ 写死任何机器的路径
String sdk = "D:\\develop\\android-sdk";
String sdk = "/workspace/work/android-sdk";

// ✗ 用当前目录当仓库根
Path repo = Paths.get("").toAbsolutePath();

// ✗ 找不到就静默用某个默认值
String jar = env != null ? env : "/some/fixed/path";
```

## 正例

```java
// ✓ 统一入口
String androidJar = TestPaths.androidJar();
Path repo         = TestPaths.repo();
Path classes      = TestPaths.appClasses();
```

shell 脚本同理（`tools/run_tests_linux.sh` 里的 `resolve_android_jar()`）：
环境变量 → `local.properties` → `ANDROID_HOME`，找不到就带提示退出。

## 找不到时必须报错，不能猜

```java
return "<找不到 android.jar：请设置 local.properties 的 sdk.dir，"
     + "或 -Dhp.android.jar=/path/to/android.jar>";
```

静默用默认路径的坏处是：**错误会延后到某个莫名的地方才爆**，
而且日志里看不出是环境问题。宁可在这里明确失败。

## 顺带两条相关规范

### 测试不要运行时重编译源码

早期 `FullReg` / `ChannelParity` / `RulesRegression` 会在运行时把若干 `.java`
拷到临时目录再 `javac`。它天然脆弱：被测类一旦多一个依赖
（`ProcessSync` / `RuntimePaths` / `GeneratedRules`…），编译就崩，
测试变成"维护源码清单"而不是"验证行为"。

**改为直接用 `assembleDebug` 编译好的 app classes**——那是装机同一份字节码，
比重新编译更能代表真实行为，而且快得多。

### 测试产物不要落在仓库根目录

`RulesRegression` 曾在 `main()` 里 `new FileOutputStream("reg-result.txt")`，
在仓库根留下 0 字节垃圾文件。产物统一写到 `test/` 下（已被 `.gitignore` 覆盖），
需要让人看到的关键结论**同时打印到 stdout**。

## 自查清单

新增或修改测试 / 脚本时，逐条过一遍：

- [ ] 没有 `D:\`、`C:\`、`/home/xxx`、`/workspace/xxx` 这类绝对路径字面量
- [ ] SDK / 仓库根 / 编译产物都通过 `TestPaths` 获取
- [ ] 找不到资源时打印可操作的修复提示，而不是静默回退
- [ ] 换一个 `local.properties`（或删掉它）后仍能跑通
- [ ] 测试产物不落在仓库根