package example

// tag::entity[]
// tag::entitywithprocedures[]
import jakarta.persistence.*

// end::entity[]
@NamedStoredProcedureQuery(
  name = "calculateSum",
  procedureName = "calculateSumInternal",
  parameters = Array(
    new StoredProcedureParameter(name = "productId", mode = ParameterMode.IN, `type` = classOf[java.lang.Long]),
    new StoredProcedureParameter(name = "result", mode = ParameterMode.OUT, `type` = classOf[java.lang.Long])
  )
)
// tag::entity[]
@Entity
class Product:
// end::entitywithprocedures[]

  @Id
  @GeneratedValue
  var id: Long = 0

  var name: String = null

  @ManyToOne(optional = false, fetch = FetchType.LAZY)
  var manufacturer: Manufacturer = null

  def this(name: String, manufacturer: Manufacturer) =
    this()
    this.name = name
    this.manufacturer = manufacturer
// end::entity[]
