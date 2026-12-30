### Architecture change

```diff
+ service accountingservice as AccountingService on go
+ accountingservice consume orders
+ checkoutservice publish orders
+ service frauddetectionservice as FraudDetectionService on kotlin
+ frauddetectionservice consume orders
+ channel orders on kafka
```
