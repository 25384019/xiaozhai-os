# XiaoZhai UI v0.4.0

完整归档：15 个独立特色组件、5 套微交互版本、1 个整体工作台。36 种微交互在 Glass Moments 与 Liquid Precision V4 中分别拆成独立 HTML（共 72 份版本文件），不是 72 种不同交互。

## 使用方法
- 解压后打开 index.html，或直接打开单文件 gallery，均可离线浏览、试用与下载源码。
- components/ 保存特色组件；collections/ 保存 5 套微交互历史版本；workspaces/ 保存整体工作台；micro-interactions/ 保存两套独立组件；packages/ 保存原工程压缩包；previews/ 保存运行截图（WebP 压缩）及开关录屏。
- manifest.json 是总索引，包含原参考入口和 HTML SHA-256。
- Google Drive 单独保留 components、collections、workspaces 与 packages；完整预览及 72 个拆分文件可从总 ZIP 获取。

## 设计与使用限制
- 建议以后以 Liquid Precision V4 为迭代起点：按控件特点单独设计交互，优先阻尼和状态表达，避免不必要的膨胀、折射或发光。此前版本保留用于对比，不代表已验收。
- 现为 UI 源码原型库，不是已封装的 Vue/npm 组件包。React 工程尚未完成依赖安装和编译验证。
- 未统一验证 60 FPS、真实麦克风识别、WebGL GPU 路径或所有参考视频逐帧一致性。部分参考链接不可访问；模拟 AI、注册、转账均未接入真实业务后端。公开发布前核查素材与设计许可。
- 本次归档不修改 XiaoZhaiOS 原项目。
