package example

import io.micronaut.transaction.TransactionOperations
import jakarta.inject.Singleton
import jakarta.persistence.EntityManager
import org.hibernate.Session

@Singleton
class ProductManager(
  entityManager: EntityManager,
  transactionManager: TransactionOperations[Session] // <1>
):

  def save(name: String, manufacturer: Manufacturer): Product =
    transactionManager.executeWrite { status => // <2>
      val product = Product(name, manufacturer)
      entityManager.persist(product)
      product
    }

  def find(name: String): Product =
    transactionManager.executeRead { status => // <3>
      status.getConnection.createQuery("from Product p where p.name = :name", classOf[Product])
        .setParameter("name", name)
        .getSingleResult
    }
