package example

import jakarta.persistence.{Entity, GeneratedValue, GenerationType, Id, ManyToOne}

@Entity
case class Product(
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY) id: Long = 0,
  name: String,
  @ManyToOne manufacturer: Manufacturer
)
