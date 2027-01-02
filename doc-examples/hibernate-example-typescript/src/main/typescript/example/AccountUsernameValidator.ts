import { PrePersist } from "java:io.micronaut.data.annotation.event";
import { Singleton } from "java:jakarta.inject";
import { Account } from "./Account";

@Singleton
export class AccountUsernameValidator {
    @PrePersist
    validateUsername(account: Account): void {
        if (!/^[a-z0-9]+$/.test(account.username)) {
            throw new Error("Invalid username");
        }
    }
}
