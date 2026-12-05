package io.github.lumine.melux.source.script

import io.github.lumine.melux.core.model.SourceErrorCode
import io.github.lumine.melux.core.model.SourceException

/** Transport or result size limits that a plugin may recover from through `errorResponse`. */
internal class SourceResponseSizeException : SourceException(
    SourceErrorCode.INVALID_RESPONSE,
    "Source response exceeded its size limit",
)
