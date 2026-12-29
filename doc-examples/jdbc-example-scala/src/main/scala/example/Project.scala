package example

import jakarta.persistence.{EmbeddedId, Entity}

@Entity
case class Project(@EmbeddedId projectId: ProjectId, name: String)
