package example

import jakarta.persistence.{Entity, GeneratedValue, Id}

@Entity
case class Manufacturer(@Id @GeneratedValue id: Long = 0, name: String)
