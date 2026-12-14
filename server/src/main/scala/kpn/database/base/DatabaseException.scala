package kpn.database.base

class DatabaseException(val message: String, cause: Throwable) extends RuntimeException(message, cause)
