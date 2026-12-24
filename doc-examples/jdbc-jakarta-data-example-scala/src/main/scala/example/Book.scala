package example

import jakarta.persistence.{Entity, GeneratedValue, Id}

@Entity
case class Book(@Id @GeneratedValue id: Long = 0, title: String, pages: Int)
