# 脚本 Hook 服务

> 提供 BeanShell 脚本可用的 Xposed Hook 能力

## 类别

API

## 类型

始终启用

## 描述

为 Java 脚本引擎提供 Xposed Hook API, 使 BeanShell 脚本能够使用 `hookBefore`、`hookAfter`、`hookReplace` 等方法拦截和修改 Java 方法的调用。脚本可以注册自定义 Hook 回调, 通过 `JavaHookApi` 与模块的 Hook 系统集成。

该功能始终启用, 是 Java 脚本引擎的基础服务。

## 使用方法

无需手动配置。Java/BeanShell 脚本使用解释器注入的全局函数 `hookBefore(member, consumer)`、`hookAfter(member, consumer)`、`hookReplace(member, function)`、`unhook(handle)`。这些函数把 Hook 归属到当前脚本实例；卸载、重载或加载失败时只清理该实例的 Hook。

`hookBefore` 只执行回调，不会因回调返回 `void` 自动拦截原方法；需要拦截时由脚本明确设置参数对象的结果。`hookReplace` 使用回调返回值替换方法结果。

停用后的旧回调不会再进入脚本解释器，回调异常会记录到脚本列表及运行日志。脚本自行绕过这些入口安装的资源，需要在自己的 `onUnload()` 中释放。
