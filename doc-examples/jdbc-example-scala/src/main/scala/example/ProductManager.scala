package example

import io.micronaut.transaction.TransactionOperations
import jakarta.inject.Singleton

import java.sql.{Connection, Statement}
import scala.util.Using

@Singleton
class ProductManager(
  connection: Connection,
  transactionManager: TransactionOperations[Connection], // <1>
  productRepository: ProductRepository
):

  def save(name: String, manufacturer: Manufacturer): Product =
    transactionManager.executeWrite { status => // <2>
      val sql = "insert into product (name, manufacturer_id) values (?, ?)"
      Using.resource(connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) { ps =>
        ps.setString(1, name)
        ps.setLong(2, manufacturer.id)
        ps.executeUpdate()
        Using.resource(ps.getGeneratedKeys) { keys =>
          keys.next()
          Product(keys.getLong(1), name, manufacturer)
        }
      }
    }

  def find(name: String): Option[Product] =
    transactionManager.executeRead { status => // <3>
      Using.resource(status.getConnection.prepareStatement("select * from product p where p.name = ?")) { ps =>
        ps.setString(1, name)
        Using.resource(ps.executeQuery()) { rs =>
          if rs.next() then Some(Product(rs.getLong("id"), rs.getString("name"), null)) else None
        }
      }
    }

  /** Creates new product using transaction operations and product repository.
    *
    * @param name the product name
    * @param manufacturer the manufacturer
    * @return the created product instance
    */
  def saveUsingRepo(name: String, manufacturer: Manufacturer): Product =
    transactionManager.executeWrite { status => // <4>
      productRepository.save(Product(0, name, manufacturer))
    }

  /** Finds product by name using transaction manager and product repository.
    *
    * @param name the product name
    * @return found product or null if none product found matching by name
    */
  def findUsingRepo(name: String): Product =
    transactionManager.executeRead { status => // <5>
      productRepository.findByName(name).orElse(null)
    }
