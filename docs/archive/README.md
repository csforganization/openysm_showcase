# 历史资料与发布档案

- **当前读者入口：**[安装与使用](<../../README.md>)、[发布与回退](<../verification/showcase-release-runbook.md>)、[当前候选验收](<../verification/showcase-maid-death-expiry.md>)。不要用历史包名推断当前客户端和专服的配对。
- **历史记录：**旧协议和最早拆包结论保留在[历史矩阵](<../verification/showcase-split-compatibility.md>)；已入 Git 的试验和验收文档保留原路径。三个旧版校验清单移到 [checksums](<checksums/>)，内容未改，清单中的 `dist/…` 路径仍相对于仓库根目录。
- **本地工作档案：**2026-12-11 整理前的分支引用与标签、未跟踪的 Aegis 作业记录和早期截图保存在本机忽略目录 `dist/archives/2026-12-11-release-prep/`。它们不进入公开源码包。`git-refs.txt` 记录原分支名和提交，`pre-merge.bundle` 可由 Git 验证或恢复；`local-docs.tar.gz` 用原相对路径保存文档（含双端拆包原始工作记录 `docs/aegis/work/2026-12-10-client-server-split/90-evidence.md`）。先在档案目录执行 `sha256sum -c SHA256SUMS`，再在独立目录中解包，不覆盖当前工作树。
- **本地运行数据：**`run/` 内的在线服、旧备份、世界、配置和模型与上述文档归档分离，不进入源码包，也不作为普通缓存清理。已有正式包保留在本机 `dist/releases/`；未签名候选放 `dist/candidates/`，不覆盖旧版本。
