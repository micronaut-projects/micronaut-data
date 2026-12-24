package example

import io.micronaut.data.annotation.Embeddable

@Embeddable
case class ProjectId(departmentId: Int, projectId: Int)
