# API/Web配布

`../10-release-management-deploy.bat` はLegacy運用のAPIとWebを更新します。設定と API/Web 配置処理は [旧 Paper Dev の更新基盤](../01-deploy-debug/Paper.md) と共用し、ビルド成果物は設定の `api.buildOutputPath` と `web.buildOutputPath` に出力します。事前検査のみ行う場合は `-PreflightOnly` を指定します。Managed運用で利用できるのは事前検査です。
