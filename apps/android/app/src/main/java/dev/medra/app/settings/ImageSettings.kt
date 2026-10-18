package dev.medra.app.settings

/** How pictures from the web are kept. A value here is a default, and the person can change it. */
data class ImageSettings(
  /** Room on disk for pictures already seen, so they are not fetched again. Zero turns the disk cache off. */
  val diskCacheMegabytes: Int = 64,
  /** The share of the app's memory that decoded pictures may take, from 0 to 1. */
  val memoryCachePercent: Double = 0.15,
  /** The longest link that is requested. A longer one is treated as no picture. */
  val maxUrlLength: Int = 2048,
)
