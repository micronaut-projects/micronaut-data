package example;

import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;

import java.util.List;

@ExecuteOn(TaskExecutors.BLOCKING)
@Controller("/entities/objectId")
public class ObjectIdEntityController {

    private final ObjectIdEntityRepository objectIdEntityRepository;

    public ObjectIdEntityController(ObjectIdEntityRepository objectIdEntityRepository) {
        this.objectIdEntityRepository = objectIdEntityRepository;
    }

    @Get
    List<ObjectIdEntity> getAll() {
        return objectIdEntityRepository.findAll();
    }

}
