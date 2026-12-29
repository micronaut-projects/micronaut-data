package example

import io.micronaut.data.annotation.{EmbeddedId, MappedEntity}

@MappedEntity
case class Project(@EmbeddedId projectId: ProjectId, name: String)
