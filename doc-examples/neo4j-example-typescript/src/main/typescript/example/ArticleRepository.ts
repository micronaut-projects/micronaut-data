import { Neo4jRepository } from "java:io.micronaut.data.neo4j.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { Article } from "./Article";

export interface ArticleRepository extends CrudRepository<Article, string> {
}

@Neo4jRepository
export abstract class ArticleRepository {
    abstract findByAuthor(author: string): Promise<Article[]>;
}
