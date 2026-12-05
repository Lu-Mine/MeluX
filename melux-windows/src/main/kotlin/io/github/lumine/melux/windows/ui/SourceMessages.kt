package io.github.lumine.melux.windows.ui

import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException
import io.github.lumine.melux.core.model.SourceStatus
import kotlinx.coroutines.CancellationException

/** Concrete Simplified Chinese copy for every failure the shell can surface. */
fun SourceErrorCode.describe(): String = when (this) {
    SourceErrorCode.AUTH_REQUIRED -> "需要登录后才能查看"
    SourceErrorCode.AUTH_EXPIRED -> "登录状态已失效，请重新登录"
    SourceErrorCode.UNAVAILABLE -> "音源暂时无法提供这部分内容"
    SourceErrorCode.NOT_FOUND -> "内容不存在或已下架"
    SourceErrorCode.NETWORK -> "网络连接失败，请检查网络后重试"
    SourceErrorCode.TIMEOUT -> "请求超时，请稍后重试"
    SourceErrorCode.INVALID_RESPONSE -> "音源返回了无法解析的数据"
    SourceErrorCode.PLUGIN -> "音源脚本运行出错"
    SourceErrorCode.UNSUPPORTED -> "当前音源不支持这项操作"
    SourceErrorCode.MISSING_PROVIDER -> "音源未启用或已被卸载"
    SourceErrorCode.AMBIGUOUS_MATCH -> "找到多个匹配结果，请提供更具体的信息"
    SourceErrorCode.CANCELLED -> "操作已取消"
    SourceErrorCode.PERMISSION_DENIED -> "音源没有访问这部分内容的权限"
    SourceErrorCode.VERIFICATION_REQUIRED -> "需要先完成安全验证"
}

fun SourceStatus.describe(): String = when (this) {
    SourceStatus.READY -> "已启用"
    SourceStatus.DISABLED -> "已停用"
    SourceStatus.NEEDS_CONFIGURATION -> "缺少必填配置"
    SourceStatus.INCOMPATIBLE -> "版本不兼容"
    SourceStatus.FAILED -> "加载失败"
}

/** Turns any failure into one line the user can act on. Never shows a stack trace. */
fun describeFailure(error: Throwable): String = when (error) {
    is CancellationException -> "操作已取消"
    is SourceException -> error.code.describe()
    is java.io.IOException -> "读写本地文件失败"
    else -> "出了点问题，请重试"
}
