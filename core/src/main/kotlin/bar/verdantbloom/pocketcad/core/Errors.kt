package bar.verdantbloom.pocketcad.core

/** Error codes shared by every pocketcad app, plus [KERNEL] for failures inside the solid kernel. */
object ErrorCode {
    const val INVALID = "E_INVALID"
    const val UNSUPPORTED = "E_UNSUPPORTED"
    const val PROFILE = "E_PROFILE"
    const val BROKEN_REF = "E_BROKEN_REF"
    const val RIM = "E_RIM"
    const val EMPTY_RESULT = "E_EMPTY_RESULT"
    const val KERNEL = "E_KERNEL"
}

/** A problem with a document. [message] is meant to be shown to the user as it is. */
open class CadException(
    val code: String,
    val featureId: String?,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Thrown by the native kernel; the evaluator turns it into a [CadException] naming the feature. */
class KernelException(message: String) : RuntimeException(message)

/** A change to a sketch that its constraints do not allow. [conflicting] names those that cannot all hold. */
class SketchConflict(sketch: String, message: String, val conflicting: Set<String>) : CadException(ErrorCode.INVALID, sketch, message)
