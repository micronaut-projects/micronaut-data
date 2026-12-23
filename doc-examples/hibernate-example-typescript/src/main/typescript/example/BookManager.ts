import { ApplicationEventPublisher } from "java:io.micronaut.context.event";
import { TransactionalEventListener } from "java:io.micronaut.transaction.annotation";
import { Singleton } from "java:jakarta.inject";
import { Transactional } from "java:jakarta.transaction";
import type { int } from "micronaut";
import { Book } from "./Book";
import { BookRepository } from "./BookRepository";

export class NewBookEvent {
    constructor(readonly book: Book) {
    }
}

@Singleton
export class BookManager {
    constructor( // <1>
        private readonly bookRepository: BookRepository,
        private readonly eventPublisher: ApplicationEventPublisher<NewBookEvent>
    ) {
    }

    @Transactional
    async saveBook(title: string, pages: int): Promise<void> {
        const book = await this.bookRepository.save(new Book(title, pages));
        this.eventPublisher.publishEvent(new NewBookEvent(book)); // <2>
    }

    @TransactionalEventListener
    onNewBook(event: NewBookEvent): void {
        console.log("book =", event.book.title); // <3>
    }
}
