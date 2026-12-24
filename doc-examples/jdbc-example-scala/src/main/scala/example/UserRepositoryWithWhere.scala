package example

import io.micronaut.data.annotation.Where

trait UserRepositoryWithWhere:

  // ...

  @Where("@.enabled = false")
  def findDisabled(): List[User]
