package example

import jakarta.persistence.{CascadeType, Entity, GeneratedValue, GenerationType, Id, OneToMany}

import java.util

@Entity
case class Book(
  @Id @GeneratedValue(strategy = GenerationType.IDENTITY) id: Long = 0,
  title: String,
  pages: Int,
  @OneToMany(cascade = Array(CascadeType.ALL), mappedBy = "book") reviews: util.Set[Review] = util.Set.of()
)
