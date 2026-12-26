"""Compare an offline Showcase backup with a staged copy before its first start.

Run this file with Python 3.10+ on either side. No Minecraft or project dependencies.
This checks copy fidelity only. It cannot detect defects already in the source.
"""

import argparse
import os
from pathlib import Path
import stat
import sys


class CopyError(ValueError):
    pass


def sections(world):
    # label, relative path, directory, required
    if world is None:
        yield "客户端配置", Path("config/openysm_showcase_client-client.toml"), False, False
        yield "客户端模型、密钥和偏好", Path("config/openysm_showcase_client"), True, True
        return
    if world.anchor or not world.parts or ".." in world.parts:
        raise CopyError("世界目录必须是实例内的相对路径")
    root = world / "openysm_showcase_server"
    yield "服务器设置", Path("server.properties"), False, True
    yield "账号缓存", Path("usercache.json"), False, False
    yield "世界元数据", world / "level.dat", False, True
    yield "世界身份", root / "server-scope", False, True
    yield "外观正文、记录和动作", root / "saved-looks", True, True
    yield "服务端配置", Path("config/openysm_showcase_server-server.toml"), False, False
    yield "世界覆盖配置", world / "serverconfig/openysm_showcase_server-server.toml", False, False
    yield "开服模板", Path("defaultconfigs/openysm_showcase_server-server.toml"), False, False
    yield "服务端模型和密钥", Path("config/openysm_showcase_server"), True, True


def attributes(path):
    info = path.lstat()
    # Windows junctions are reparse points but may not be reported as symlinks.
    if stat.S_ISLNK(info.st_mode) or getattr(info, "st_file_attributes", 0) & stat.FILE_ATTRIBUTE_REPARSE_POINT:
        raise CopyError("存在链接，请使用独立、完整的普通文件副本")
    if not (stat.S_ISREG(info.st_mode) or stat.S_ISDIR(info.st_mode)):
        raise CopyError("存在非常规文件")
    return info


def locate(instance, relative, directory, required):
    target = instance / relative
    path = instance
    for part in relative.parts:
        path /= part
        try:
            info = attributes(path)
        except FileNotFoundError:
            if not required:
                return None
            raise CopyError("缺少必需的文件或目录") from None
        if stat.S_ISDIR(info.st_mode) != (path != target or directory):
            raise CopyError("文件或目录类型异常")
    return path


def count_matching(left, right, links, *, omit_cache=False):
    a, b = attributes(left), attributes(right)
    if os.path.samestat(a, b):
        raise CopyError("两份数据指向同一文件或目录")
    if stat.S_ISDIR(a.st_mode) != stat.S_ISDIR(b.st_mode):
        raise CopyError("文件和目录类型不一致")
    if stat.S_ISDIR(a.st_mode):
        ignored = {"cache"} if omit_cache else set()
        names = set(os.listdir(left)) - ignored
        if names != set(os.listdir(right)) - ignored:
            raise CopyError("文件清单不同，存在遗漏、多余或改名的项目")
        return sum(count_matching(left / name, right / name, links) for name in names)
    # Different relative names may refer to the same file in the other tree.
    # Retain identities only for hard links, even for a large model collection.
    for side, info in enumerate((a, b)):
        if info.st_nlink > 1:
            identity = info.st_dev, info.st_ino
            if identity in links[1 - side]:
                raise CopyError("两份数据以不同名称指向同一文件")
            links[side].add(identity)
    if a.st_size != b.st_size:
        raise CopyError("文件大小不一致")
    with left.open("rb") as source, right.open("rb") as copy:
        while True:
            data = source.read(256 * 1024)
            if data != copy.read(256 * 1024):
                raise CopyError("文件内容不一致")
            if not data:
                break
        for original, file in ((a, source), (b, copy)):
            end = os.fstat(file.fileno())
            if not os.path.samestat(original, end) or (original.st_size, original.st_mtime_ns) != (
                    end.st_size, end.st_mtime_ns):
                raise CopyError("文件在检查期间发生变化，请先停服或退出客户端")
    return 1


def compare(backup, staged, world=None):
    """Return checked file counts. Never include account, model or key names in output."""
    label = "实例目录"
    try:
        roots = attributes(backup), attributes(staged)
        if not all(stat.S_ISDIR(info.st_mode) for info in roots) or os.path.samestat(*roots):
            raise CopyError("请选择两份不同的实例目录")
        counts = {}
        links = set(), set()
        for label, relative, directory, required in sections(world):
            left = locate(backup, relative, directory, required)
            right = locate(staged, relative, directory, required)
            if left is None and right is None:
                continue
            if left is None or right is None:
                raise CopyError("只有一份实例存在此文件")
            counts[label] = count_matching(left, right, links, omit_cache=relative.parent == Path("config"))
        if not sum(counts.values()):
            raise CopyError("没有可比对的数据")
        return counts
    except CopyError as error:
        raise CopyError(f"{label}检查未通过，{error}") from None
    except (OSError, RecursionError) as error:
        raise CopyError(f"{label}读取失败，请核对路径和权限（{type(error).__name__}）") from None


def main():
    parser = argparse.ArgumentParser(description="首次启动前只读比对两份已关闭实例的 Showcase 数据")
    parser.add_argument("backup", type=Path, help="原实例备份根目录")
    parser.add_argument("staged", type=Path, help="待升级实例根目录")
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--world", type=Path, help="专服的实际世界相对路径，例如 world")
    mode.add_argument("--client", action="store_true", help="比对客户端")
    args = parser.parse_args()
    try:
        counts = compare(args.backup, args.staged, args.world)
    except CopyError as error:
        print(error, file=sys.stderr)
        return 1
    for name, count in counts.items():
        print(f"{name}核对了 {count} 个文件")
    print("以上文件逐字节一致。请另行验证原始存档是否可用，并保留完整备份。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
