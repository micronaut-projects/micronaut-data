package example.notification

import io.micronaut.aop.{InterceptorBean, MethodInterceptor, MethodInvocationContext}
import io.micronaut.context.annotation.Requires
import io.micronaut.data.annotation.ChangeListener
import io.micronaut.data.notification.ChangeEvent
import jakarta.inject.Singleton

import java.util.concurrent.{LinkedBlockingQueue, TimeUnit}

/** Records the events that the listener has handled. */
@Singleton
@Requires(env = Array("oracle-cqn"))
@InterceptorBean(Array(classOf[ChangeListener]))
class ChangeEventRecorder extends MethodInterceptor[Object, Object]:

  private val events = LinkedBlockingQueue[ChangeEvent[Library]]()

  override def intercept(context: MethodInvocationContext[Object, Object]): Object =
    val result = context.proceed()
    events.add(context.getParameterValues()(0).asInstanceOf[ChangeEvent[Library]])
    result

  def poll(): Option[ChangeEvent[Library]] = Option(events.poll(10, TimeUnit.SECONDS))
