package example

import jakarta.persistence.{Entity, GeneratedValue, Id, Version}

// tag::student[]
@Entity
class Student:

  @Id
  @GeneratedValue
  var id: Long = 0

  @Version
  var version: Long = 0
// end::student[]

  var name: String = null
