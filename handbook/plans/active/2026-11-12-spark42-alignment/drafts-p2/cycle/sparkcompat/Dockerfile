# Spark 对照测试的运行环境(2026-12-17 人定:仿照本机 dev03 的运行环境做镜像，传到 hpdev 跑)。
# 与本机一致的地方:Ubuntu 25.04、Python 3.13 + sqltest-venv 同一批包(requirements.txt 由 pip freeze 生成)、
# mysql 客户端 8.4、JDK 17/21 原样拷贝到 /usr/java、Spark 4.2.0 发行版在 /opt/cluster/spark/oss-4.2.0、
# Spark 3.5.2 的 185 个 jar 按本机 maven 仓库的原路径放好，并附本机解析好的 spark_cp.txt(harness 的
# 3.5 classpath 原样复用，顺序不变，镜像里不需要 maven)。时区 Asia/Shanghai、LANG en_US.UTF-8 同本机。
# 不含本机 /opt/cluster/spark/oss-3.5.2 的 Kyuubi 配置(harness 不用它)。由 build.sh 准备构建上下文。
FROM ubuntu:25.04
# 基础镜像没有 CA 证书，所以 apt 先走 http 镜像源
ENV DEBIAN_FRONTEND=noninteractive TZ=Asia/Shanghai LANG=en_US.UTF-8 LC_ALL=en_US.UTF-8
RUN sed -i 's#http://archive.ubuntu.com#http://mirrors.tuna.tsinghua.edu.cn#; s#http://security.ubuntu.com#http://mirrors.tuna.tsinghua.edu.cn#' /etc/apt/sources.list.d/ubuntu.sources \
 && apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates tzdata locales python3 python3-venv mysql-client curl \
      procps less rsync \
 && ln -sf /usr/share/zoneinfo/Asia/Shanghai /etc/localtime && echo Asia/Shanghai > /etc/timezone \
 && sed -i 's/^# *en_US.UTF-8/en_US.UTF-8/' /etc/locale.gen && locale-gen \
 && rm -rf /var/lib/apt/lists/*
# cycle.sh 以 1026:1026(hpdev 的 app)执行;Hadoop UGI 登录要求 uid 在 passwd 里有名字
RUN groupadd -g 1026 app && useradd -u 1026 -g 1026 -M -d /tmp -s /bin/bash app
# hpdev 上的常驻容器(每个版本一个，容器里用 sr-cluster.sh 起单 FE + 单 BE;--init 回收 BE 停止后的僵尸进程):
#   docker network create --subnet 172.31.41.0/24 sr-sparkcompat-net
#   docker run -d --init --name sr-sparkcompat-35 --hostname sr-sparkcompat-35 --network sr-sparkcompat-net --ip 172.31.41.35 \
#     --restart unless-stopped --cpus 32 --memory 80g --ulimit nofile=655350:655350 -e TZ=Asia/Shanghai \
#     -v /usr/local/devstack/workspaces/starrocks/port41:/workspace -v /usr/local/devstack/sparkcompat/src:/sparksrc:ro \
#     -v /usr/local/devstack/sparkcompat/cluster-35:/sr sr-sparkcompat:1.2        (42 同理，换 -42 与 .42)
COPY requirements.txt /opt/sqltest-venv-requirements.txt
RUN python3 -m venv /opt/sqltest-venv \
 && /opt/sqltest-venv/bin/pip install --no-cache-dir -i https://mirrors.tuna.tsinghua.edu.cn/pypi/web/simple \
      -r /opt/sqltest-venv-requirements.txt
COPY ctx/usr/java /usr/java
COPY ctx/opt/cluster/spark/oss-4.2.0 /opt/cluster/spark/oss-4.2.0
COPY ctx/usr/local/devstack/maven/repository /usr/local/devstack/maven/repository
COPY ctx/spark_cp.txt /opt/sparkcompat/spark_cp.txt
ENV JAVA_HOME=/usr/java/jdk-17.0.17 PATH=/usr/java/jdk-17.0.17/bin:/opt/sqltest-venv/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
WORKDIR /workspace
CMD ["sleep", "infinity"]
