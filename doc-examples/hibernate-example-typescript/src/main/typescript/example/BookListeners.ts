import { PostPersistEventListener, PrePersistEventListener } from "java:io.micronaut.data.event.listeners";
import { Singleton } from "java:jakarta.inject";
import { Book } from "./Book";

@Singleton
export class BeforeBookPersist implements PrePersistEventListener.Required<Book> { // <1>
    prePersist(book: Book): boolean {
        console.debug("Inserting book:", book.title);
        return true; // <2>
    }
}

@Singleton
export class AfterBookPersist implements PostPersistEventListener.Required<Book> { // <3>
    postPersist(book: Book): void {
        console.debug("Book inserted:", book.title);
    }
}
