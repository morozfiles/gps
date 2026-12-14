package ua.obdgps.nav

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URI

/** Entry point for external Maps links. Explicit Google launch avoids resolver loops. */
class MapsLinkActivity:Activity(){
    private var request=0
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        val raw=if(intent.action==Intent.ACTION_SEND)intent.getStringExtra(Intent.EXTRA_TEXT) else intent.dataString
        val link=raw?.let(MapsLinkParser::extract)
        if(link==null){Toast.makeText(this,"Поддерживаемая ссылка на карту не найдена",Toast.LENGTH_LONG).show();finish();return}
        AlertDialog.Builder(this).setTitle("Открыть с помощью")
            .setItems(arrayOf("Наш навигатор — GPS/OBD","Google Карты")){_,which->
                if(which==0)openOur(link) else openGoogle(link)
            }.setNegativeButton("Отмена"){_,_->finish()}.setOnCancelListener{finish()}.show()
    }
    private fun openGoogle(link:String){
        try{
            startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(link)).setPackage("com.google.android.apps.maps"))
        }catch(e:Exception){
            Toast.makeText(this,"Google Карты не установлены или не поддерживают ссылку",Toast.LENGTH_LONG).show()
        }
        finish()
    }
    private fun openOur(link:String){
        val n=++request
        val progress=AlertDialog.Builder(this).setMessage("Открываю точку на карте…")
            .setNegativeButton("Отмена"){_,_->request++;finish()}.setCancelable(false).show()
        Thread{
            val result=runCatching{
                var url=URI(link)
                if(MapsLinkParser.shortLink(url)){
                    var resolved=false
                    for(i in 0 until 8){
                        require(MapsLinkParser.supportedWeb(url))
                        val connection=url.toURL().openConnection() as HttpURLConnection
                        val next=try{
                            connection.instanceFollowRedirects=false
                            connection.connectTimeout=6000
                            connection.readTimeout=6000
                            connection.setRequestProperty("User-Agent","Mozilla/5.0 (Android) AppleWebKit/537.36 Chrome/130.0 Mobile Safari/537.36")
                            val code=connection.responseCode
                            if(code in 300..399)connection.getHeaderField("Location") else null
                        }finally{connection.disconnect()}
                        if(next==null){resolved=!MapsLinkParser.shortLink(url);break}
                        url=url.resolve(next)
                        require(MapsLinkParser.supportedWeb(url))
                        if(!MapsLinkParser.shortLink(url) && MapsLinkParser.parse(url.toString())!=null){resolved=true;break}
                    }
                    require(resolved){"Не удалось раскрыть короткую ссылку"}
                }
                MapsLinkParser.parse(url.toString())?:error("Не удалось определить точку назначения")
            }
            runOnUiThread{
                if(isFinishing||isDestroyed||n!=request)return@runOnUiThread
                progress.dismiss()
                result.fold(onSuccess={target->
                    val launch={
                        startActivity(Intent(this,GoogleDrMapActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            .putExtra("shared_map_destination",target.query))
                        finish()
                    }
                    if(target.partial)AlertDialog.Builder(this).setTitle("Маршрут из Google Карт")
                        .setMessage("Наш навигатор построит собственный маршрут до конечной точки. Исходный старт и промежуточные точки не переносятся.")
                        .setPositiveButton("Открыть цель"){_,_->launch()}
                        .setNeutralButton("Google Карты"){_,_->openGoogle(link)}
                        .setNegativeButton("Отмена"){_,_->finish()}.setOnCancelListener{finish()}.show()
                    else launch()
                },onFailure={
                    AlertDialog.Builder(this).setTitle("Не удалось открыть ссылку")
                        .setMessage(it.localizedMessage?:"Неизвестный формат")
                        .setPositiveButton("Google Карты"){_,_->openGoogle(link)}
                        .setNegativeButton("Закрыть"){_,_->finish()}.setOnCancelListener{finish()}.show()
                })
            }
        }.start()
    }
}
