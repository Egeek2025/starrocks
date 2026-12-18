#!/usr/bin/env python3
"""tree-manifest.py: git blob 清单的生成与核对(dev03 与 hpdev 都用;hpdev 上没有 git)。

  tree-manifest.py commit   <repo> <commit> <out>   提交里的文件(TOPS 下)-> 清单
  tree-manifest.py worktree <repo> <out>            本机工作树里跟踪的和未跟踪(不含忽略)的文件(TOPS 下)-> 清单
  tree-manifest.py verify   <root> <manifest> [--need <file>] [--no-extras]
        root 下逐个核对清单里的文件:git blob 哈希、可执行位(100755)、软链接目标。
        --need:把缺失或不同的路径写进 <file>(a1-base-sync.sh 据此只补这些文件)。
        额外文件:清单顶层目录下、不在清单里的源文件(口径见 is_source;构建目录不看,见 SKIP_DIRS);有就算失败(会被编译或被测试读到),
        --no-extras 时不查。
        退出码:0 = 全部一致且没有额外文件;1 = 有差异。
清单格式与 tpcds/verify-tree.py 相同:"<mode> <blob sha1>\t<path>",每行一个文件。
"""
import hashlib, os, subprocess, sys

TOPS = ["be", "fe", "gensrc", "java-extensions", "build-support", "bin", "conf", "thirdparty",
        "env.sh", "run-be-ut.sh", "run-fe-ut.sh", "build.sh"]
# 构建与运行产物所在的目录名(任何层级):不看额外文件
SKIP_DIRS = {"target", "build", ".git", "__pycache__", "ut_build_Release", "ut_build_Debug", "ut_build_ASAN",
             "build_Release", "ut_ports", "mocked"}
# 只在树的前两层(如 be/output、fe/log)才算运行产物的目录名;更深处同名的目录(如 Java 包 .../log)照常检查
SHALLOW_SKIP = {"output", "log", "spill", "plugins", "ut_dir", "temp_dir", "storage_root_path", "fe_plugins"}


def is_source(rel):
    """额外文件只算会被编译、生成或被测试读到的:某层 src/ 下的文件、be/test/ 下的文件(用例与测试数据)、
    gensrc 的输入(script/thrift/proto)、各模块的 pom.xml。测试运行留下的日志、pseudo_cluster_* 等不算(与 wp7-fe/12-check.sh
    只看 */src/* 的口径相同,另加 be/test 与 gensrc)。"""
    parts = rel.split("/")
    return ("src" in parts[1:-1] or rel.startswith("be/test/") or parts[0] == "gensrc" and len(parts) > 2
            and parts[1] in ("script", "thrift", "proto") or parts[-1] == "pom.xml")


def blob(path):
    data = os.readlink(path).encode() if os.path.islink(path) else open(path, "rb").read()
    return hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest()


def mode_of(path):
    if os.path.islink(path):
        return "120000"
    return "100755" if os.stat(path).st_mode & 0o111 else "100644"


def write(out, rows):
    with open(out, "w") as f:
        for mode, sha, p in sorted(rows, key=lambda r: r[2]):
            if "\t" in p or "\n" in p:
                sys.exit(f"STOP: path with tab/newline: {p!r}")
            f.write(f"{mode} {sha}\t{p}\n")
    print(f"{out}: {len(rows)} files")


def cmd_commit(repo, commit, out):
    raw = subprocess.run(["git", "-C", repo, "ls-tree", "-r", "-z", commit, "--", *TOPS],
                         check=True, capture_output=True).stdout
    rows = []
    for ent in raw.split(b"\0"):
        if not ent:
            continue
        meta, p = ent.split(b"\t", 1)
        mode, typ, sha = meta.decode().split()
        if typ != "blob":
            sys.exit(f"STOP: {typ} entry in {commit}: {p!r} (submodule?)")
        rows.append((mode, sha, p.decode()))
    write(out, rows)


def cmd_worktree(repo, out):
    raw = subprocess.run(["git", "-C", repo, "ls-files", "-co", "--exclude-standard", "-z", "--", *TOPS],
                         check=True, capture_output=True).stdout
    rows = []
    for p in sorted(set(raw.decode().split("\0"))):
        if not p:
            continue
        f = os.path.join(repo, p)
        if not os.path.lexists(f):          # deleted in the worktree but still tracked: not part of the tree
            continue
        rows.append((mode_of(f), blob(f), p))
    write(out, rows)


def cmd_verify(root, man, need=None, extras=True):
    want = {}
    for line in open(man):
        meta, p = line.rstrip("\n").split("\t", 1)
        want[p] = meta.split()
    bad, miss, wrongmode, needs = [], [], [], []
    for p, (mode, sha) in want.items():
        f = os.path.join(root, p)
        if not os.path.lexists(f):
            miss.append(p); needs.append(p); continue
        if blob(f) != sha:
            bad.append(p); needs.append(p); continue
        m = mode_of(f)
        if m != mode:
            wrongmode.append(f"{p} ({m}, want {mode})"); needs.append(p)
    extra = []
    if extras:
        tops = {p.split("/")[0] for p in want}
        for t in sorted(tops):
            base = os.path.join(root, t)
            if not os.path.isdir(base) or os.path.islink(base):
                continue
            for d, ds, fs in os.walk(base):
                depth = os.path.relpath(d, root).count("/") + 1
                ds[:] = [x for x in ds if x not in SKIP_DIRS and not (depth <= 2 and x in SHALLOW_SKIP)
                         and not os.path.islink(os.path.join(d, x))]
                for x in fs:
                    r = os.path.relpath(os.path.join(d, x), root)
                    if r not in want and is_source(r):
                        extra.append(r)
    for tag, lst in (("MISSING", miss), ("DIFF", bad), ("MODE", wrongmode), ("EXTRA", extra)):
        for p in lst[:20]:
            print(tag, p)
        if len(lst) > 20:
            print(f"{tag} ... {len(lst) - 20} more")
    if need:
        with open(need, "w") as f:
            f.writelines(p + "\n" for p in needs)
    print(f"checked {len(want)} files under {root}: {len(bad)} differ, {len(miss)} missing, {len(wrongmode)} wrong mode, "
          f"{len(extra) if extras else 'not checked'} extra")
    return 0 if not (bad or miss or wrongmode or extra) else 1


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[:1] == ["commit"] and len(a) == 4:
        cmd_commit(*a[1:])
    elif a[:1] == ["worktree"] and len(a) == 3:
        cmd_worktree(*a[1:])
    elif a[:1] == ["verify"] and len(a) >= 3:
        need = a[a.index("--need") + 1] if "--need" in a else None
        sys.exit(cmd_verify(a[1], a[2], need, "--no-extras" not in a))
    else:
        sys.exit(__doc__)
