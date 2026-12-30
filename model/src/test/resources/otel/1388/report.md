### Architecture change

```diff
- service featureflagservice as FeatureFlagService on elixir
- featureflagservice write ffs
- store ffs on postgres
- actor operator
- operator call featureflagservice via frontendproxy
- adservice call featureflagservice
+ adservice call flagd
- cartservice call featureflagservice
+ cartservice call flagd
+ service flagd
- productcatalogservice call featureflagservice
+ productcatalogservice call flagd
- recommendationservice call featureflagservice
+ recommendationservice call flagd
```
