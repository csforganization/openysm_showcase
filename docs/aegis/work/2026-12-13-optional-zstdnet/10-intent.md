# 按运行环境选择模型 Zstandard 编解码器

基线 `08ca20e`，干净分支起点，工作分支 `optional-zstdnet-codec`。依据后续专服要求修订范围：客户端及共享核心不带 zstd-jni；专服仍带一份当前平台的私有 JNI，不注册为 Fabric 模组。两端优先复用 ZstdNet 选中的内嵌绑定；仅独立专服可再尝试私有库，最后均可用 Java。单机和 LAN 房主沿用客户端规则。

验证分包和依赖解析、加载失败、Java/JNI 互通、LOOK v5 单帧与 1 MiB 窗口、MXC 多帧和资源限额、联机传输。不改变渲染、连接协议、ZstdNet 或原实例，不签发、部署或交付安装包。
