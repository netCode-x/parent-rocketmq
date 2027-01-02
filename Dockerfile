# 使用官方 Redis 7.2 Alpine 镜像（体积小）
FROM redis:7.2-alpine

# 复制自定义配置文件
COPY redis.conf /usr/local/etc/redis/redis.conf

# 数据目录挂载点
VOLUME ["/data"]

# 暴露 Redis 默认端口
EXPOSE 6379

# 启动 Redis，使用docker 容器内部路径
CMD ["redis-server", "/usr/local/etc/redis/redis.conf"]