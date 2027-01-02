
docker stop rocketmq-redis && docker rm rocketmq-redis


docker build --no-cache -t rocketmq-redis:7.2 .

docker run -d --name rocketmq-redis -p 6379:6379 -v redis-data:/data rocketmq-redis:7.2

# 验证
docker inspect rocketmq-redis --format 'Cmd={{.Config.Cmd}}'

# 验证密码和 AOF：
docker exec rocketmq-redis redis-cli -a YourStrongPassword info persistence | grep aof_enabled