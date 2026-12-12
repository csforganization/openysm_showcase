# 同名作者头像的可恢复边界

基线 `3f006c6`。用无头像、同名（红）、另一作者（绿）、同名（蓝）的文件夹模型，经实际格式 32 写入、读回，再调用客户端头像映射并解码。旧版第一位同名作者[应为红色却得到蓝色](<../../.upstream-probe/author-avatars-proof/before.log#L30>)。原因是旧映射用最后一张同名图覆盖此前所有图。两个详情页均按作者位置访问同一份注册表。

[客户端映射](<../../client/src/main/java/org/openysm/showcase/resource/YSMClientMapper.java#L434-L486>)直接使用导入对象的行号和 MXC 明确索引。普通缓存只写非空头像，次序不变。对名称序列正向求最早匹配行，反向求最晚匹配行，两者相同才按位置绑定。这样即使有缺图，也可以利用中间另一位作者的图片确定同名图在前还是在后。两次线性扫描，仅在组装时使用，不改源文件、核心、协议和磁盘缓存。

若相邻两位同名作者仅一人有头像，交换归属后旧缓存的头像字段相同。此时保留原有按名称查找，仍可能两人显示同一图；顺序不匹配时也沿用旧查找。直接解析的源对象保有行号，但普通文件夹进入目录后会经过缓存，重新导入不能保证消歧。未来若写入端保留每个作者的位置，应优先使用明确位置，而非从顺序恢复。

- [像素与 MXC 回归](<../../.upstream-probe/author-avatars-proof/after.log>)：`modelImportSmokeTest mxcImportSmokeTest`，覆盖完整、缺图、可辨、不可辨及无序输入。另用独立 Python 参考算法枚举两种名字、最多八行的 18,660 种有效序列，与所有合法位置组合相符，不计作 Java 用例。
- [构建](<../../.upstream-probe/author-avatars-proof/build.log>)：`build assembleShowcaseClient verifyNativeJar nativeSmokeTest` 通过。测试客户端 `1.2.1-avatars.audit+mc26.2` 与正式专服 `1.2.0+mc26.2` 内嵌核心逐字节相同。
- [三客户端隔离联机](<../../.upstream-probe/author-avatars-proof/actions.log#L28-L47>)：`--actions --native`，发布者重启再切回 LOCAL 后，读取实际模型详情注册表，三行分别为空、32 像素宽、256 像素宽。检查到纹理解码，不含屏幕截图或远端作者元数据承诺。日志为本地忽略文件。未发布或部署。
