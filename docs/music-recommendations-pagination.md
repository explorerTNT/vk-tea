# Постраничная загрузка рекомендаций

На текущей базе подтверждения постраничного контракта `audio.getRecommendations` не найдено. Поэтому Tea запрашивает один список и не отправляет предположительные `offset` или курсор. Это относится как к личным рекомендациям, так и к похожим трекам; наличие `count` в ответе само по себе не подтверждает способ получения следующей страницы.

Проверенные локальные референсы (`vk-tea-reference/` доступен только для чтения и не входит в Git):

- Coffee `jadx-code/sources/su/operator555/vkcoffee/api/audio/AudioGetRecommendations.java`: запрос личных рекомендаций задаёт `user_id` и `count=200`.
- Coffee `jadx-code/sources/su/operator555/vkcoffee/fragments/AudioListFragment.java`: `AudioGetSim` задаёт `target_audio` и `count=200`; `doLoadData(int offset, int count)` не передаёт эти аргументы в `AudioGetSim`. `loadRecommendations()` создаёт `AudioGetRecommendations` без смещения.
- Официальный клиент `official-jadx/sources/xsna/b35.java`, метод `m(Boolean, String)`: сформированный `audio.getRecommendations` содержит необязательный `target_audio`, `count` и `is_child`, но не содержит параметра смещения или курсора.
- Официальный клиент `official-jadx/sources/com/vk/api/generated/audio/dto/AudioGetRecommendationsResponseDto.java`: DTO содержит поля `count` и `items`; поля продолжения у него нет.

Эти наблюдения ограничены изученными реализациями и не доказывают, что у VK никогда не было или не появится другого контракта. Чтобы добавить пагинацию, нужны подтверждённые параметры и способ определить продолжение для используемого метода и токена. Реальный VK API и права конкретного токена не проверялись.
