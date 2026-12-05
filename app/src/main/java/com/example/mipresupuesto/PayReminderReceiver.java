package com.example.mipresupuesto;
import android.content.*;
import android.app.*;
import android.os.Build;

public class PayReminderReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel c=new NotificationChannel("payments","Recordatorios de pago",NotificationManager.IMPORTANCE_DEFAULT);
            ((NotificationManager)context.getSystemService(Context.NOTIFICATION_SERVICE)).createNotificationChannel(c);
        }
        Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(context,"payments"):new Notification.Builder(context);
        b.setSmallIcon(android.R.drawable.ic_dialog_info)
         .setContentTitle("Fecha de pago")
         .setContentText("Actualiza tu salario y presupuesto para este período.")
         .setAutoCancel(true);
        ((NotificationManager)context.getSystemService(Context.NOTIFICATION_SERVICE)).notify(intent.getIntExtra("id",1),b.build());
    }
}
