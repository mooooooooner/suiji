package cn.suiji.ledger

import java.time.LocalTime

fun quietAt(time:LocalTime) = time < LocalTime.of(8,30) || time >= LocalTime.of(22,30)

// 授权过期、限流、服务端错误及未收到响应时保留原请求。
fun canDismissSubmission(code:Int) = code in listOf(400,404,409,413,422)
