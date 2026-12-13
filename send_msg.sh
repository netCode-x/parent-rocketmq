#!/bin/bash
# ============================================
# RocketMQ 消息发送测试脚本  ./send-msg.sh 10 2  发送 10 条，每次间隔 2 秒
# ============================================

set -e

# ============================================
# 配置区（按需修改）
# ============================================
HOST="192.168.100.110"
PORT="4567"
API_PATH="/api/rocketmq/send"
TOPIC="T_yangkaihu"
TAG=""                 # 可选，按需填写
KEY=""                 # 可选，按需填写
MESSAGE="hello world"  # 消息体

# 发送次数，默认 1
COUNT="${1:-1}"

# 每次发送间隔（秒），默认 1
INTERVAL="${2:-1}"

URL="http://${HOST}:${PORT}${API_PATH}"

# ============================================
# 工具函数
# ============================================
print_header() {
    echo "=========================================="
    echo "RocketMQ 消息发送测试"
    echo "=========================================="
    echo "  URL:      ${URL}"
    echo "  Topic:    ${TOPIC}"
    echo "  Message:  ${MESSAGE}"
    echo "  Count:    ${COUNT}"
    echo "  Interval: ${INTERVAL}s"
    echo "=========================================="
    echo ""
}

send_once() {
    local idx="$1"
    local resp
    local http_code

    echo ">>> [${idx}] 发送: ${MESSAGE}"

    resp=$(curl -s -w "\n%{http_code}" -X POST "${URL}" \
        -H "accept: application/json" \
        -H "X-RocketMQ-Topic: ${TOPIC}" \
        -H "Content-Type: application/json" \
        -d "\"${MESSAGE}\"" 2>&1) || {
        echo "    ❌ curl 执行失败"
        return 1
    }

    http_code=$(echo "${resp}" | tail -n1)
    body=$(echo "${resp}" | sed '$d')

    if [ "${http_code}" = "200" ]; then
        echo "    ✅ HTTP ${http_code}"
        echo "    Response: ${body}"
    else
        echo "    ❌ HTTP ${http_code}"
        echo "    Response: ${body}"
        return 1
    fi
    echo ""
}

# ============================================
# 主流程
# ============================================
print_header

# 检查依赖
if ! command -v curl >/dev/null 2>&1; then
    echo "错误: 未找到 curl，请先安装"
    exit 1
fi

# 检查服务是否可达
echo "检查服务可达性..."
if ! curl -s -o /dev/null -w "%{http_code}" --connect-timeout 3 "http://${HOST}:${PORT}/" >/dev/null 2>&1; then
    echo "⚠️  无法连接到 ${HOST}:${PORT}，请确认服务已启动"
    echo ""
fi

SUCCESS=0
FAIL=0

for i in $(seq 1 "${COUNT}"); do
    if send_once "${i}"; then
        SUCCESS=$((SUCCESS + 1))
    else
        FAIL=$((FAIL + 1))
    fi

    if [ "${i}" -lt "${COUNT}" ]; then
        sleep "${INTERVAL}"
    fi
done

# ============================================
# 结果统计
# ============================================
echo "=========================================="
echo "发送完成"
echo "  成功: ${SUCCESS}"
echo "  失败: ${FAIL}"
echo "=========================================="

if [ "${FAIL}" -gt 0 ]; then
    exit 1
fi
exit 0