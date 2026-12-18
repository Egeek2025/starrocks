"""b30conf.py: conf.sh 的参数给 python 脚本用(source conf.sh 后取值;两边机器都能用)。"""
import os, subprocess
_here = os.path.dirname(os.path.abspath(__file__))


def conf(*names):
    out = subprocess.run(["bash", "-c", f'. "{_here}/conf.sh" && ' + " && ".join(f'printf "%s\\0" "${{{n}}}"' for n in names)],
                         check=True, capture_output=True, text=True).stdout.split("\0")
    return dict(zip(names, out))


def side(s):
    """-> (container, tree in the container, tree on the host, output dir) of branch|base"""
    c = conf("BR_C", "BR_TREE", "BR_HTREE", "BASE_C", "BASE_TREE", "BASE_HTREE", "GATE")
    if s == "branch":
        return c["BR_C"], c["BR_TREE"], c["BR_HTREE"], f"{c['GATE']}/branch"
    if s == "base":
        return c["BASE_C"], c["BASE_TREE"], c["BASE_HTREE"], f"{c['GATE']}/base"
    raise SystemExit("side must be branch or base")
