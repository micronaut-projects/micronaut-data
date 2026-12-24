import { Join } from "java:io.micronaut.data.annotation";
import { MongoRepository } from "java:io.micronaut.data.mongodb.annotation";
import { CrudRepository } from "java:io.micronaut.data.repository";
import { ObjectId } from "java:org.bson.types";
import { provided } from "micronaut";
import type { JavaOptional } from "micronaut";
import { Country } from "./Country";
import { Project } from "./Project";
import { ProjectId } from "./ProjectId";

export interface CountryRepository extends CrudRepository<Country, ObjectId> {
}

@MongoRepository
export abstract class CountryRepository {
    @Join("regions")
    findById(id: ObjectId): Promise<JavaOptional<Country>> {
        return provided();
    }
}

export interface ProjectRepository extends CrudRepository<Project, ProjectId> {
}

@MongoRepository
export abstract class ProjectRepository {
}
