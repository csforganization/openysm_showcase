# 原画公开包：开发版离线验证

基线 `79b18af`（客户端 1.2.2 / 服务端 1.2.1）。开发版客户端 `1.2.3-dev.1`、服务端 `1.2.2-dev.1` 和共享核心 `1.0.0-dev.17` 使用 `appearance_v18`。LOOK v5 字节布局未改变，但 v17 观察端会拒绝部分新输入。没有部署或发布。

## 本地原文件对照

7 个模型体版本为 9 或 15 的 `.ysm` 文件，按输入顺序匿名记录。基线有 6 个先被贴图尺寸拒绝，另一个先被空骨骼名拒绝。新代码用 `YSMBinaryDeserializer` 读取原文件，按新服默认策略打包，用 `LookPackage.verifyBody` 复核长度和摘要，经 `readExact` 后核对所有主模型及附件的贴图数量、名称、尺寸、RGBA 字节，以及骨骼名称、父级和立方体数量。初始化测试用默认装配后调用 `ShowcaseModels.assemble`。两种压缩器各通过 7/7，文件前后字节未变。

| 输入 | 贴图数 | JNI 压缩字节 | Java 压缩字节 | 展开字节 |
| --- | ---: | ---: | ---: | ---: |
| 1 | 2 | 2833464 | 9903264 | 75472403 |
| 2 | 3 | 1900416 | 7876845 | 149645868 |
| 3 | 1 | 425863 | 2116145 | 68916807 |
| 4 | 1 | 1042336 | 11482716 | 69758382 |
| 5 | 1 | 966409 | 11413659 | 69412578 |
| 6 | 5 | 30810630 | 46786144 | 120048863 |
| 7 | 3 | 1253603 | 8170231 | 102161533 |

JNI 路径另将每张装配后的 `OuterFileTexture` 解码为 `NativeImage`，按宽高和全部 ARGB 逐像素匹配源 RGBA，16/16 一致。未上传模型，未做这七份文件的 TCP 联机、显卡绘制或原版 YSM 运行时对照。旧服已保存的 8 MB 策略仍会拒绝部分正文；OP 可按需将 `MaxUploadMB` 改为 `0`，不另设上传限额。

## 无需私有模型的回归

```sh
./gradlew showcaseLookProjectionSmokeTest lookPackageSmokeTest mxcImportSmokeTest \
  modelImportSmokeTest encryptedLookCacheSmokeTest showcaseDemandSmokeTest \
  publishedMolangSmokeTest lookPackageStressTest showcaseTransferPressureTest encryptedCacheStressTest
```

覆盖 4096² 主贴图、8192×2048 材质、宽 16385 的原始 RGBA、灰度 PNG、空名骨骼和动作、独立根节点、重复名与循环、截断与溢出、上传策略和缓存。宽行用例只验证字节格式，不代表设备可以上传该尺寸到 GPU。
