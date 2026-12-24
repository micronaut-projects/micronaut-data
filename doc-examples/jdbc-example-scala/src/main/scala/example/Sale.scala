package example

import jakarta.persistence.{Entity, GeneratedValue, Id, ManyToOne}

@Entity
case class Sale(
  @Id @GeneratedValue id: Long = 0,
  @ManyToOne product: Product,
  quantity: Quantity
)
