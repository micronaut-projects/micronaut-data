package example

import io.micronaut.data.graph.model.criteria.GraphCriteria
import io.micronaut.data.repository.jpa.criteria.PredicateSpecification

// tag::specifications[]
object MovieSpecifications:

  def releasedAfter(year: Int): PredicateSpecification[Movie] = // <1>
    (root, criteriaBuilder) => criteriaBuilder.greaterThan(root.get[Integer]("released"), Integer.valueOf(year))

  def directedBy(name: String): PredicateSpecification[Movie] = // <2>
    (root, criteriaBuilder) => criteriaBuilder.equal(root.join[Movie, Person]("directors").get[String]("name"), name)
// end::specifications[]

  // tag::graphCriteria[]
  def withRoles(): PredicateSpecification[Movie] = // <1>
    (root, criteriaBuilder) => GraphCriteria.related(root, "roles")

  def connectedTo(title: String, hops: Int): PredicateSpecification[Movie] = // <2>
    (root, criteriaBuilder) => GraphCriteria.connected(root, classOf[Movie], criteriaBuilder.literal(title), hops)
  // end::graphCriteria[]
