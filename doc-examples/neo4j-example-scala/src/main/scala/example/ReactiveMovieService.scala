package example

import io.micronaut.transaction.annotation.Transactional
import jakarta.inject.Singleton
import reactor.core.publisher.Mono

@Singleton
class ReactiveMovieService(movieRepository: ReactiveMovieRepository):

  // tag::transactional[]
  @Transactional // <1>
  def saveAndCount(movie: Movie): Mono[java.lang.Long] =
    movieRepository.save(movie).`then`(movieRepository.count()) // <2>
  // end::transactional[]
