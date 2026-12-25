package example;

import io.micronaut.data.annotation.*;

@Embeddable
// tag::class-example[]
@JsonSubView(entity = Teacher.class)
public class TeacherSubView {
    @Id
    @MappedProperty(value = "id")
    private Long teachID;

    @MappedProperty(value = "name")
    private String teacher;

    // getters and setters
    // end::class-example[]

    public Long getTeachID() {
        return teachID;
    }

    public void setTeachID(Long teachID) {
        this.teachID = teachID;
    }

    public String getTeacher() {
        return teacher;
    }

    public void setTeacher(String teacher) {
        this.teacher = teacher;
    }
    // tag::class-example[]
}
// end::class-example[]
