package example

import jakarta.persistence.Embeddable

@Embeddable
case class ProjectId(departmentId: Int, projectId: Int)
