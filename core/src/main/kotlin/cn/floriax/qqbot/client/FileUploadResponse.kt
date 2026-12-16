package cn.floriax.qqbot.client

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 富媒体上传响应：file_info 用于后续 msg_type=7 的 media 字段，ttl 为其有效期（秒）。
 *
 * @author WangZhiYao
 * @since 2026/10/26
 */
@Serializable
internal data class FileUploadResponse(
    @SerialName("file_info") val fileInfo: String,
    val ttl: Long = 0,
)
