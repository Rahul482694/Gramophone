package io.github.rahul482694.gramophone.logic.utils.data

data class GitHubUser(
    val login: String,
    val link: Boolean,
    val name: String?,
    val avatar: Int,
    val contributed: Int
)