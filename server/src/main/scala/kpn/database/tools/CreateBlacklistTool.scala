package kpn.database.tools

import kpn.database.base.DatabaseImpl
import kpn.database.util.Mongo.codecRegistry
import kpn.server.analyzer.engine.changes.data.Blacklist
import kpn.server.analyzer.engine.changes.data.BlacklistEntry
import kpn.server.repository.BlacklistRepositoryImpl
import org.mongodb.scala.MongoClient

object CreateBlacklistTool {

  def main(args: Array[String]): Unit = {
    val client = MongoClient("mongodb://localhost:27017")
    try {
      val mongoDatabase = client.getDatabase("kpn-next").withCodecRegistry(codecRegistry)
      val database = new DatabaseImpl(mongoDatabase)

      val repo = new BlacklistRepositoryImpl(database)
      println(repo.get())

      database.blacklists.save(
        Blacklist(
          routes = Seq(
            BlacklistEntry(
              21805478L,
              "Réseau de l'Ain à vélo",
              "geen route"
            )
          )
        )
      )
    } finally {
      client.close()
    }
  }
}
