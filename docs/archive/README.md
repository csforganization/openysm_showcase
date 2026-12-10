# 历史资料与发布档案

- **当前读者入口：**[安装与使用](<../../README.md>)、[发布与回退](<../verification/showcase-release-runbook.md>)、[当前候选验收](<../verification/showcase-compile-time-modules.md>)。不要用历史包名推断当前客户端和专服的配对。
- **历史记录：**旧协议和最早拆包结论保留在[历史矩阵](<../verification/showcase-split-compatibility.md>)；已入 Git 的试验和验收文档保留原路径。三个旧版校验清单移到 [checksums](<checksums/>)，内容未改，清单中的 `dist/…` 路径仍相对于仓库根目录。
- **本地工作档案：**2026-12-11 整理前的分支引用与标签、未跟踪的 Aegis 作业记录和早期截图保存在本机忽略目录 `dist/archives/2026-12-11-release-prep/`。它们不进入公开源码包。`git-refs.txt` 记录原分支名和提交，`pre-merge.bundle` 可由 Git 验证或恢复；`local-docs.tar.gz` 用原相对路径保存文档（含双端拆包原始工作记录 `docs/aegis/work/2026-12-10-client-server-split/90-evidence.md`）。先在档案目录执行 `sha256sum -c SHA256SUMS`，再在独立目录中解包，不覆盖当前工作树。
- **本机发行目录：**`dist/candidates/` 仅保留当前未签名候选。已删除旧候选、旧签发包、本地旧单体及其原始验收日志，不另做产物归档。旧校验清单、历史文档中的本地文件链接仅记录当时的位置；需复跑历史对照时自备对应版本。Git 恢复包和仍受版本控制的验收摘要不受此项影响。
- **测试服与存档：**按本轮要求，仓库测试服已停，`run/` 和其中的测试世界、存档备份已删除；历史部署日志中的旧实例或旧备份路径仅作为当时记录，不是当前回退点。源码、发行 JAR 和原 CFS 客户端不在删除范围。
