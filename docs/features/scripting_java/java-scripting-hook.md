# 脚本引擎 (Java)

入口：WeKit 设置 → 功能 → 脚本 (Java) → 脚本引擎 (Java)。

脚本目录固定为 `/storage/emulated/0/Android/data/com.tencent.mm/wuyu/scripts_java/`，由微信主进程创建。每个脚本至少包含：

```text
scripts_java/example/
├── info.prop
└── main.java
```

`info.prop` 可填写 `name`、`author`、`version` 和 `updateTime`，`main.java` 为 BeanShell/Java 脚本正文。例如：

```properties
name=示例脚本
author=作者
version=1.0
```

点击功能进入脚本列表，可新建示例、导入 ZIP、刷新列表、复制路径、打开目录，并分别启停或重载脚本。ZIP 支持根目录直接放 `info.prop`、`main.java`，或仅包含一层脚本目录；导入不覆盖同名脚本。

先启用 Java 引擎，再启用需要的脚本。新放入、新建和导入的脚本默认停用；列表开关启用后写入 `enabled.flag`，停用时写入 `disabled.flag` 并移除启用标记。只有明确启用且未带停用标记的脚本会随微信启动加载。引擎已开启时，脚本开关立即加载或卸载该脚本；引擎关闭时只保存选择。

刷新列表只扫描文件；手动重载会先调用旧实例的 `onUnload()`，清理其资源，再重新读取 `info.prop`、`main.java` 创建新解释器并调用 `onLoad()`。列表区分「已启用，未加载」和「已加载」，显示加载或回调错误。加载失败的实例不会加入宿主事件分发表。

首次更新会把旧内部目录中的脚本复制到新目录，保留源文件和旧启用状态，已有外置同名目录保持原样。已完成迁移后，删除外置脚本不会在下次启动时从旧源复活。配置导入导出包含外置 Java/Python 脚本；Java 的 `getString`、`putString` 等插件配置保存于内部 `wekit/java/data/<脚本目录名>/config.prop`，首次使用会复制旧 `config.prop`。

管理器按脚本分别回收全局函数注册的 Hook、延时/网络任务、通知和 JAR 加载器；停用一个脚本不会移除另一个脚本的 Hook。运行时扩展包、DEX 缓存、数据库和插件私有数据仍在微信内部目录。文件管理器对 `Android/data` 的访问由系统决定，打开失败时会显示原因并复制路径。

脚本在微信进程内运行，可使用模块提供的宿主事件和[Hook 服务](java-hook-api.md)。只运行可信脚本；关闭脚本不能保证撤销它已经造成的任意修改。
