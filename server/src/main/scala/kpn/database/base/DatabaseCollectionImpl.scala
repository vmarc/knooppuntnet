package kpn.database.base

import kpn.api.base.ObjectId
import kpn.api.base.WithId
import kpn.api.base.WithObjectId
import kpn.api.base.WithStringId
import kpn.core.util.Log
import kpn.database.util.Mongo
import org.mongodb.scala.MongoCollection
import org.mongodb.scala.MongoExecutionTimeoutException
import org.mongodb.scala.MongoSocketException
import org.mongodb.scala.bson.conversions.Bson
import org.mongodb.scala.model.Aggregates.project
import org.mongodb.scala.model.Filters.equal
import org.mongodb.scala.model.Filters.in
import org.mongodb.scala.model.Projections.fields
import org.mongodb.scala.model.Projections.include
import org.mongodb.scala.model.ReplaceOneModel
import org.mongodb.scala.model.ReplaceOptions

import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import scala.concurrent.Await
import scala.concurrent.Awaitable
import scala.concurrent.duration.Duration
import scala.reflect.ClassTag

class DatabaseCollectionImpl[T: ClassTag](collection: MongoCollection[T]) extends DatabaseCollection[T] {

  override def native: MongoCollection[T] = collection

  override def aggregate[R: ClassTag](
    pipeline: Seq[Bson],
    log: Log,
    allowDiskUse: Boolean,
    duration: Duration
  ): Seq[R] = {
    if (log.isTraceEnabled) {
      log.trace(Mongo.pipelineString(pipeline))
    }

    val future = collection.aggregate[R](pipeline).allowDiskUse(allowDiskUse).toFuture()
    awaitAggregateResult(future, duration, pipeline, log)
  }

  override def optionAggregate[R: ClassTag](
    pipeline: Seq[Bson],
    log: Log,
    duration: Duration
  ): Option[R] = {
    if (log.isTraceEnabled) {
      log.trace(Mongo.pipelineString(pipeline))
    }
    val future = collection.aggregate[R](pipeline).headOption()
    awaitAggregateResult(future, duration, pipeline, log)
  }

  override def stringPipelineAggregate[R: ClassTag](
    pipelineString: String,
    pipelineArgs: Map[String, String],
    log: Log,
    duration: Duration
  ): Seq[R] = {

    val pipelineStringWithArgs = pipelineArgs.foldLeft(pipelineString) { case (string, arg) =>
      string.replaceAll(arg._1, arg._2)
    }
    val pipeline = new MongoQuery().toPipeline(pipelineStringWithArgs)
    if (log.isTraceEnabled) {
      log.trace(Mongo.pipelineString(pipeline))
    }
    val future = collection.aggregate[R](pipeline).toFuture()
    awaitAggregateResult(future, duration, pipeline, log)
  }

  override def findOne[R: ClassTag](filter: Bson, log: Log): Option[R] = {
    log.debugElapsed {
      val contextText = s"findOne - collection: '$collectionName'"
      val doc = Log.context(contextText) {
        val timeout = Duration(120, TimeUnit.SECONDS)
        val future = collection.find[R](filter).maxTime(timeout).headOption()
        awaitResult(future, timeout, log)
      }
      (contextText, doc)
    }
  }

  override def find[R: ClassTag](filter: Bson, log: Log): Seq[R] = {
    log.debugElapsed {
      val contextText = s"find - collection: '$collectionName'"
      val docs = Log.context(contextText) {
        val timeout = Duration(5, TimeUnit.MINUTES)
        val future = collection.find[R](filter).maxTime(timeout).toFuture()
        awaitResult(future, timeout, log)
      }
      (s"$contextText, docs= ${docs.size}", docs)
    }
  }

  override def findById(_id: Long, log: Log): Option[T] = {
    log.debugElapsed {
      val contextText = s"findById - collection: '$collectionName', _id: ${_id}"
      val doc = Log.context(contextText) {
        val timeout = Duration(30, TimeUnit.SECONDS)
        val future = collection.find[T](equal("_id", _id)).maxTime(timeout).headOption()
        awaitResult(future, timeout, log)
      }
      (contextText, doc)
    }
  }

  override def findByStringId(_id: String, log: Log): Option[T] = {
    log.debugElapsed {
      val contextText = s"findByStringId - collection: '$collectionName', _id: ${_id}"
      val doc = Log.context(contextText) {
        val timeout = Duration(30, TimeUnit.SECONDS)
        val future = collection.find[T](equal("_id", _id)).maxTime(timeout).headOption()
        awaitResult(future, timeout, log)
      }
      (contextText, doc)
    }
  }

  override def findByObjectId(objectId: ObjectId, log: Log): Option[T] = {
    log.debugElapsed {
      val contextText = s"findByObjectId - collection: '$collectionName', _id: $objectId"
      val doc = Log.context(contextText) {
        val timeout = Duration(30, TimeUnit.SECONDS)
        val future = collection.find[T](equal("_id", objectId.raw)).maxTime(timeout).headOption()
        awaitResult(future, timeout, log)
      }
      (contextText, doc)
    }
  }

  override def findByIds(ids: Seq[Long], log: Log): Seq[T] = {
    if (ids.nonEmpty) {
      log.debugElapsed {
        val contextText = s"findByIds - collection: '$collectionName', ids: ${ids.mkString(", ")}"
        val docs = Log.context(contextText) {
          val timeout = Duration(30, TimeUnit.SECONDS)
          val filter = in("_id", ids: _*)
          val future = collection.find[T](filter).maxTime(timeout).toFuture()
          awaitResult(future, timeout, log)
        }
        (contextText, docs)
      }
    }
    else {
      Seq.empty
    }
  }

  override def findAll(log: Log): Seq[T] = {
    log.debugElapsed {
      val contextText = s"find - collection: '$collectionName'"
      val docs = Log.context(contextText) {
        val timeout = Duration(30, TimeUnit.SECONDS)
        val future = collection.find[T]().maxTime(timeout).toFuture()
        awaitResult(future, timeout, log)
      }
      (s"$contextText, docs: ${docs.size}", docs)
    }
  }

  override def save(doc: T, log: Log): Unit = {
    log.debugElapsed {
      val (id, filter) = doc match {
        case withId: WithId => (withId._id.toString, equal("_id", withId._id))
        case withStringId: WithStringId => (withStringId._id, equal("_id", withStringId._id))
        case withObjectId: WithObjectId => (withObjectId._id.oid, equal("_id", withObjectId._id.raw))
        case _ => throw new IllegalArgumentException("document does not have an id")
      }
      val contextText = s"save - collection: '$collectionName', _id: $id"
      val result = Log.context(contextText) {
        val timeout = Duration(5, TimeUnit.MINUTES)
        val future = collection.replaceOne(filter, doc, ReplaceOptions().upsert(true)).toFuture()
        awaitResult(future, timeout, log)
      }
      (contextText, result)
    }
  }

  override def bulkSave(docs: Seq[T], log: Log): Unit = {
    if (docs.nonEmpty) {
      val contextText = s"bulkSave() ${docs.size} docs"
      val requests = docs.map { doc =>
        val filter = doc match {
          case withId: WithId => equal("_id", withId._id)
          case withStringId: WithStringId => equal("_id", withStringId._id)
          case _ => throw new IllegalArgumentException("document does not have an id")
        }
        ReplaceOneModel[T](filter, doc, ReplaceOptions().upsert(true))
      }
      Log.context(contextText) {
        val timeout = Duration(2, TimeUnit.MINUTES)
        val future = native.bulkWrite(requests).toFuture()
        awaitResult(future, timeout, log)
      }
    }
  }

  override def delete(_id: Long, log: Log): Unit = {
    log.debugElapsed {
      val contextText = s"delete - collection: '$collectionName', _id: ${_id}"
      val result = Log.context(contextText) {
        val filter = equal("_id", _id)
        val timeout = Duration(30, TimeUnit.SECONDS)
        val future = collection.deleteOne(filter).toFuture()
        awaitResult(future, timeout, log)
      }
      (contextText, result)
    }
  }

  override def deleteByStringId(_id: String, log: Log): Unit = {
    log.debugElapsed {
      val contextText = s"delete - collection: '$collectionName', _id: ${_id}"
      val result = Log.context(contextText) {
        val filter = equal("_id", _id)
        val timeout = Duration(30, TimeUnit.SECONDS)
        val future = collection.deleteOne(filter).toFuture()
        awaitResult(future, timeout, log)
      }
      (contextText, result)
    }
  }

  override def deleteByObjectId(objectId: ObjectId, log: Log): Unit = {
    log.debugElapsed {

      val contextText = s"delete - collection: '$collectionName', _id: ${objectId.oid}"
      val result = Log.context(contextText) {
        val filter = equal("_id", objectId.raw)
        val timeout = Duration(30, TimeUnit.SECONDS)
        val future = collection.deleteOne(filter).toFuture()
        awaitResult(future, timeout, log)
      }
      (contextText, result)
    }
  }

  override def deleteMany(filter: Bson, log: Log): Unit = {
    log.debugElapsed {
      val contextText = s"deleteMany - collection: '$collectionName'"
      val result = Log.context(contextText) {
        val timeout = Duration(30, TimeUnit.SECONDS)
        val future = collection.deleteMany(filter).toFuture()
        awaitResult(future, timeout, log)
      }
      (contextText, result)
    }
  }

  override def ids(log: Log): Seq[Long] = {
    log.debugElapsed {
      val contextText = s"ids() collection: '$collectionName'"
      val docs = Log.context(contextText) {
        val timeout = Duration(15, TimeUnit.MINUTES)
        val future = collection.find[Id]().projection(fields(include("_id"))).maxTime(timeout).toFuture()
        awaitResult(future, timeout, log)
      }
      (s"$contextText, ids: ${docs.size}", docs.map(_._id))
    }
  }

  override def stringIds(log: Log): Seq[String] = {
    log.debugElapsed {
      val contextText = s"stringIds() collection: '$collectionName'"
      val docs = Log.context(contextText) {
        val timeout = Duration(15, TimeUnit.MINUTES)
        val future = collection.find[StringId]().projection(fields(include("_id"))).maxTime(timeout).toFuture()
        awaitResult(future, timeout, log)
      }
      (s"$contextText, ids: ${docs.size}", docs.map(_._id))
    }
  }

  override def objectIds(log: Log): Seq[ObjectId] = {
    aggregate[ObjectIdId](Seq(project(fields(include("_id")))), log).map(_._id)
  }

  override def insertMany(docs: Seq[T], log: Log): Unit = {
    if (docs.nonEmpty) {
      log.debugElapsed {
        val ids = docs.map {
          case withId: WithId => withId._id
          case withStringId: WithStringId => withStringId._id
          case _ => "?"
        }
        val contextText = s"insertMany - collection: '$collectionName', insert ${docs.size} docs, ids: ${ids.mkString(", ")}"
        val resultString = Log.context(contextText) {
          val timeout = Duration(1, TimeUnit.MINUTES)
          val future = collection.insertMany(docs).toFuture()
          val result = awaitResult(future, timeout, log)
          if (!result.wasAcknowledged()) {
            ", not acknowledged"
          }
          else if (docs.sizeIs != result.getInsertedIds.size()) {
            s", docs.size does not match number of inserted docs: ${result.getInsertedIds.size()}"
          }
          else {
            ""
          }
        }
        val message = s"$contextText$resultString"
        (message, ())
      }
    }
  }

  override def countDocuments(log: Log): Long = {
    log.debugElapsed {
      val contextText = s"countDocuments - collection: '$collectionName'"
      val count = Log.context(contextText) {
        val timeout = Duration(1, TimeUnit.MINUTES)
        val future = collection.countDocuments().toFuture()
        awaitResult(future, timeout, log)
      }
      val message = s"$contextText: $count"
      (message, count)
    }
  }

  override def countDocuments(filter: Bson, log: Log): Long = {
    log.debugElapsed {
      val contextText = s"countDocuments - collection: '$collectionName'"
      val count = Log.context(contextText) {
        val timeout = Duration(1, TimeUnit.MINUTES)
        val future = collection.countDocuments(filter).toFuture()
        awaitResult(future, timeout, log)
      }
      val message = s"$contextText: $count"
      (message, count)
    }
  }

  override def updateOne(filter: Bson, update: Seq[Bson], log: Log): Unit = {
    log.debugElapsed {
      val contextText = s"update - collection: '$collectionName'"
      val updateResult = Log.context(contextText) {
        val timeout = Duration(1, TimeUnit.MINUTES)
        val future = collection.updateOne(filter, update).toFuture()
        awaitResult(future, timeout, log)
      }
      val message = s"$contextText: ${updateResult.getModifiedCount}"
      (message, ())
    }
  }

  override def drop(log: Log): Unit = {
    val contextText = s"drop()"
    Log.context(contextText) {
      val timeout = Duration(1, TimeUnit.MINUTES)
      val future = collection.drop().toFuture()
      awaitResult(future, timeout, log)
    }
  }

  private def collectionName: String = collection.namespace.getCollectionName

  private def awaitAggregateResult[A](awaitable: Awaitable[A], duration: Duration, pipeline: Seq[Bson], log: Log): A = {
    try {
      Await.result(awaitable, duration)
    }
    catch {
      case e: MongoSocketException =>
        throw handleException2(pipeline, log, e)
      case e: MongoExecutionTimeoutException =>
        throw handleException2(pipeline, log, e)
      case e: TimeoutException =>
        throw handleException2(pipeline, log, e)
      case e: Exception =>
        val pipelineString = Mongo.pipelineString(pipeline)
        val message = s"Error executing aggregation pipeline on collection '$collectionName'\n$pipelineString"
        val wrapperException = new RuntimeException(message, e)
        log.error("mongodb error", wrapperException)
        throw wrapperException
    }
  }

  private def awaitResult[A](awaitable: Awaitable[A], duration: Duration, log: Log): A = {
    try {
      Await.result(awaitable, duration)
    }
    catch {
      case e: MongoSocketException =>
        throw handleException(log, e)
      case e: MongoExecutionTimeoutException =>
        throw handleException(log, e)
      case e: TimeoutException =>
        throw handleException(log, e)
      case e: Exception =>
        val message = s"Error in collection '$collectionName'"
        val wrapperException = new RuntimeException(message, e)
        log.error("mongodb error", wrapperException)
        throw wrapperException
    }
  }

  private def handleException(log: Log, e: Exception): DatabaseException = {
    val message = s"Timeout in collection '$collectionName'"
    val wrapperException = new DatabaseException(message, e)
    log.error("mongodb timeout error", wrapperException)
    wrapperException
  }

  private def handleException2(pipeline: Seq[Bson], log: Log, e: Exception): DatabaseException = {
    val pipelineString = Mongo.pipelineString(pipeline)
    val message = s"Timeout executing aggregation pipeline on collection '$collectionName'\n$pipelineString"
    val wrapperException = new DatabaseException(message, e)
    log.error("mongodb timeout error", wrapperException)
    wrapperException
  }
}
