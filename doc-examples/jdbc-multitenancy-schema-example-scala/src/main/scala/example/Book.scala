package example

import io.micronaut.data.annotation.{GeneratedValue, Id, MappedEntity}

@MappedEntity
case class Book(@Id @GeneratedValue id: Long = 0, title: String, pages: Int)
