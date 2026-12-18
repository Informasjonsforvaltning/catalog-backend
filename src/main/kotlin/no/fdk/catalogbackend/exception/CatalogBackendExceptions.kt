package no.fdk.catalogbackend.exception

class NotFoundException(message: String) : RuntimeException(message)

class BadRequestException(message: String?) : RuntimeException(message)

class ConflictException(message: String?) : RuntimeException(message)

class InternalServerErrorException(message: String?) : RuntimeException(message)

/** A change with no authenticated user to name in its history. */
class UnidentifiedUserException(message: String) : RuntimeException(message)

class ServiceUnavailableException(message: String?, cause: Throwable? = null) : RuntimeException(message, cause)
