package com.script.rhino

class RhinoInterruptError(override val cause: Throwable) : Error()

class RhinoRecursionError : Error("Maximum recursion depth exceeded.")

class RhinoTimeoutError(
    message: String = "Script execution timed out or exceeded instruction budget."
) : Error(message)
