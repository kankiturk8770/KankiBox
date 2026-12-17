package app.kankibox.importer

/** Input the importer cannot turn into a server; [message] is shown to the user as is. */
class ImportException(message: String) : Exception(message)
