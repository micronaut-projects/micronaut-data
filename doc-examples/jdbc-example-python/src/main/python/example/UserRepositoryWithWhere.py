from micronaut.data.annotation import Where
from micronaut.data.jdbc.annotation import JdbcRepository
from micronaut.data.model.query.builder.sql import Dialect
from micronaut.data.repository import GenericRepository

from example.User import User


@JdbcRepository(dialect=Dialect.H2)
class UserRepositoryWithWhere(GenericRepository[User, int]):

    # ...

    @Where("@.userEnabled = false")
    def findAll(self) -> list[User]: ...
