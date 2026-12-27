package bar.verdantbloom.pocketcad.core

/** Error codes shared by every pocketcad app, plus [KERNEL] for failures inside the solid kernel. */
object ErrorCode {
    const val INVALID = "E_INVALID"
    const val EMPTY_RESULT = "E_EMPTY_RESULT"
    const val KERNEL = "E_KERNEL"
}

/** A problem with a document. [message] is meant to be shown to the user as it is. */
class CadException(
    val code: String,
    val featureId: String?,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Thrown by the native kernel; the evaluator turns it into a [CadException] naming the feature. */
class KernelException(message: String) : RuntimeException(message)
