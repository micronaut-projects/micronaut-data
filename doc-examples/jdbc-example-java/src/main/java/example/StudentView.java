package example;

import io.micronaut.data.annotation.GeneratedValue;
import io.micronaut.data.annotation.JsonView;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.data.annotation.Relation;
import io.micronaut.data.annotation.sql.JoinColumn;
import java.util.List;

// tag::class-example[]
@JsonView(entity = Student.class)
public class StudentView {
    @Id
    @GeneratedValue(GeneratedValue.Type.IDENTITY)
    private Long id;

    private String name;

    @JoinColumn(name = "id", referencedColumnName = "student_id")
    @Relation(Relation.Kind.ONE_TO_MANY)
    private List<StudentScheduleSubView> schedule;

    // getters and setters
    // end::class-example[]

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public List<StudentScheduleSubView> getSchedule() {
        return schedule;
    }

    public void setSchedule(List<StudentScheduleSubView> schedule) {
        this.schedule = schedule;
    }
    // tag::class-example[]
}
// end::class-example[]
