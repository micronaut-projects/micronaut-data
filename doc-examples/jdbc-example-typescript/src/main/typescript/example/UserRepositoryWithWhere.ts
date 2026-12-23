import { Where } from "java:io.micronaut.data.annotation";
import { provided } from "micronaut";
import { User } from "./User";

export abstract class UserRepositoryWithWhere {
    // ...
    @Where("@.enabled = false")
    findDisabled(): Promise<User[]> {
        return provided();
    }
}
