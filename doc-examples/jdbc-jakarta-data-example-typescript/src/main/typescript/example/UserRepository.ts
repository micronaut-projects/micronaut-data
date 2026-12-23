import { JdbcRepository } from "java:io.micronaut.data.jdbc.annotation";
import { Dialect } from "java:io.micronaut.data.model.query.builder.sql";
import { Limit } from "java:jakarta.data";
import { By, Delete, Find, Insert, OrderBy, Param, Query, Repository, Save, Update } from "java:jakarta.data.repository";
import { provided } from "micronaut";
import type { int, long } from "micronaut";
import { User } from "./User";

/** The methods that the chapter about Jakarta Data shows inline. */
@Repository
@JdbcRepository({ dialect: Dialect.H2 })
export abstract class UserRepository {
    @Find
    @OrderBy("lastName")
    @OrderBy("firstName")
    findAll(): Promise<User[]> {
        return provided();
    }

    @Find
    byEmail(@By("email") email: string): Promise<User[]> {
        return provided();
    }

    @Query("SELECT u FROM User u WHERE u.status = :status")
    findByCustomQuery(status: string): Promise<User[]> {
        return provided();
    }

    @Save
    save(user: User): Promise<User> {
        return provided();
    }

    @Update
    update(user: User): Promise<User> {
        return provided();
    }

    @Insert
    insert(user: User): Promise<User> {
        return provided();
    }

    @Delete
    delete(user: User): Promise<void> {
        return provided();
    }

    @Query("SELECT u FROM User u WHERE u.department = :dept")
    findByDepartment(@Param("dept") department: string): Promise<User[]> {
        return provided();
    }

    abstract findByFirstName(firstName: string, limit: Limit): Promise<User[]>;

    abstract findByLastName(lastName: string): Promise<User[]>;

    abstract findByEmail(email: string): Promise<User | null>;

    abstract findByAgeGreaterThan(age: int): Promise<User[]>;

    abstract countByStatus(status: string): Promise<long>;

    abstract existsByEmail(email: string): Promise<boolean>;

    abstract deleteByLastName(lastName: string): Promise<void>;
}
