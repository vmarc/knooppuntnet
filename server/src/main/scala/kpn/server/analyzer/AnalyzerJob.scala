package kpn.server.analyzer

import kpn.core.util.Log
import kpn.server.config.Mailer
import org.springframework.scheduling.annotation.Scheduled

class AnalyzerJob(applicationName: String, analyzer: Analyzer, mailer: Mailer) {

  private val log = Log(classOf[AnalyzerJob])

  var init = false
  var aborted = false

  @Scheduled(fixedDelay = 5000)
  def analyze(): Unit = {
    if (!aborted) {
      doAnalyze()
    }
  }

  private def doAnalyze(): Unit = {
    if (!init) {
      load()
    }
    if (!aborted) {
      process()
    }
  }

  private def load(): Unit = {
    try {
      analyzer.load()
    }
    catch {
      case e: Exception =>
        log.error("Aborted during initial load", e)
        val text = s"""${e.getMessage}${e.getStackTrace.mkString("\n")}"""
        mailer.send(s"$applicationName analyzer aborted during initial load", text)
        aborted = true
    }
    init = true
  }

  private def process(): Unit = {
    try {
      analyzer.process()
    }
    catch {
      case e: Exception =>
        log.error("Aborted", e)
        val text = s"""${e.getMessage}${e.getStackTrace.mkString("\n")}"""
        mailer.send(s"$applicationName analyzer aborted", text)
        aborted = true
    }
  }
}
