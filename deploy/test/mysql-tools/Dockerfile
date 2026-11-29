# 数据库恢复工具镜像（INF-07）：官方 mysql:8.4 镜像只有 mysqldump，没有回放 binlog 用的 mysqlbinlog。
# 这里在同一镜像上补装同版本客户端包里的 mysqlbinlog，只在 scripts/restore.sh 中临时运行，不替换数据库服务本身。
# 客户端包与镜像内的 server-minimal 包有同名文件（版本相同），所以校验签名后用 rpm 覆盖安装。
# 在本机构建（服务器访问不了 Docker Hub）：scripts/push-images.sh 会自动构建并上传。
FROM mysql:8.4.13
ARG CLIENT_RPM=mysql-community-client-8.4.13.1-1.el9.x86_64.rpm
RUN cd /tmp \
 && curl -fsSLO "https://repo.mysql.com/yum/mysql-8.4-community/el/9/x86_64/${CLIENT_RPM}" \
 && rpm --import /etc/pki/rpm-gpg/RPM-GPG-KEY-mysql \
 && rpm -K "${CLIENT_RPM}" | grep -q 'digests signatures OK' \
 && rpm -i --nodeps --replacefiles "${CLIENT_RPM}" \
 && rm -f "/tmp/${CLIENT_RPM}" \
 && mysqlbinlog --version
