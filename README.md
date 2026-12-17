# LanPrint（局域网轻量级打印）

> **Vibe Code 声明**：本项目为 **Vibe Code**（由 AI 辅助设计、编写与迭代调试的工程），代码按现状提供，使用前请自行测试验证。

[![License: PolyForm Noncommercial 1.0.0](https://img.shields.io/badge/License-PolyForm%20Noncommercial%201.0.0-orange.svg)](./LICENSE)
![Vibe Code](https://img.shields.io/badge/Built%20with-Vibe%20Code-blue.svg)

一款超轻量（约 **1.2 MB**）的 Android 局域网通用打印机客户端与系统打印服务，采用 Jetpack Compose + Material 3 Expressive 风格 UI，专门针对系统自带打印服务异常的局域网黑白激光打印机（实测目标机型：**HP LaserJet Pro M202n**）提供开箱即用的 IP 直连与通用驱动打印体验。

## 核心特性

- **多协议直连**：支持 TCP 9100 (Raw / HP JetDirect)、IPP (631)、LPD (515)，支持手动输入 IP 探测及局域网一键扫描。
- **多通用驱动引擎**：
  - **通用 PCL 5e/5c 光栅（默认推荐）**：支持 **45° 激光聚簇网屏**（仿 HP 激光机硬件挂网 + Dot-Gain 亮度补偿，彻底消除传统误差扩散的条纹与中灰发脏）、**蛇形误差扩散** 与 **高对比锐利黑白** 三种半色调模式，流式分条带 + TIFF PackBits 无损压缩，低内存占用且永不触发打印机内存溢出。
  - **PostScript 8-bit 灰度**：直接流式输出 8-bit `/DeviceGray` 图像（ASCII85 + RunLengthDecode），由支持 PostScript 3 的打印机（如 HP M202n）进行硬件原生挂网。
  - **PDF 直打（PJL 封装）** 与 **PWG Raster（8-bit sGray）**。
- **所见即所得打印预览**：
  - 实时统计并展示文档总页数、打印页码范围与实际消耗纸张数；
  - 支持全屏双指缩放查看、纸张边距虚线辅助、激光黑白效果 / 文档原貌切换；
  - 自动识别横图 / 横版 PDF 并同步纸张方向，严格保持预览构图、方向、边距与实纸出图一致。
- **系统打印服务集成**：注册为 Android `PrintService`，可从相册、浏览器、微信、WPS 等其他应用的「打印」菜单直接调用，也支持通过系统「分享」打开 PDF / 图片 / 纯文本。
- **极致轻量化**：零原生 `.so` 依赖、内嵌最小必要矢量图标、开启 R8 代码与资源裁剪，Release APK 仅约 **1.2 MB**。

## 本地构建

环境要求：JDK 21、Android SDK (API 34)、Gradle 8.10.2。

```bash
gradle assembleRelease
```

Release 产物位于 `app/build/outputs/apk/release/app-release.apk`，仓库预构建包位于 [`release/LanPrint.apk`](./release/LanPrint.apk)。

## 作者

- **LZR_114514**

## 开源与使用协议

本项目采用 **[PolyForm Noncommercial License 1.0.0](./LICENSE)**（[官方条款](https://polyformproject.org/licenses/noncommercial/1.0.0)）：

- **允许**：个人学习、研究、实验、自用、修改源代码以及面向非商业目的的二次开发与分发（分发时需保留本协议与声明）。
- **禁止**：任何形式的商业使用、商业分发、企业内部商业生产环境部署或以营利为目的的二次打包与售卖。

> Required Notice: LanPrint by LZR_114514 (Vibe Code Project) — Licensed under PolyForm Noncommercial License 1.0.0.
